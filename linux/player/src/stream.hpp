#pragma once
#include "td.hpp"
#include "range.hpp"
#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <poll.h>
#include <sstream>
#include <array>
#include <algorithm>
#include <cctype>
#include <cerrno>

namespace relay {
class Stream {
    Td& td;
    int file;
    int64_t total;
    std::filesystem::path cache_root;
    int listener=-1;
    int cache_fd=-1;
    std::ofstream trace;
    std::chrono::steady_clock::time_point created=std::chrono::steady_clock::now();
    std::chrono::steady_clock::time_point last_request=created-5s;
    void note(const std::string& msg) {
        if(trace)trace<<std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now()-created).count()<<" ms "<<msg<<std::endl;
    }
    std::string path="/"+hex_token()+"/video";
    uint16_t port=0;
    std::atomic<bool> stop{false};
    std::thread worker;
    int64_t window_start=-1,window_end=-1;
    static constexpr int64_t window=16LL*1024*1024;
    static constexpr size_t chunk=256*1024;
    static std::string lower(std::string s){
        for(char& c:s)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
        return s;
    }
    void close_cache() {
        if(cache_fd>=0){close(cache_fd);cache_fd=-1;}
    }
    // A TDLib file may move from its temporary to its final path. Resolve
    // again whenever a verified span is exhausted, never read sparse holes.
    void open_cache() {
        close_cache();
        auto f=td.ask(J{{"@type","getFile"},{"file_id",file}},1200ms);
        if(kind(f)!="file"||f.value("id",0)!=file||!f.contains("local"))return;
        auto raw=f["local"].value("path",std::string());
        if(raw.empty())return;
        std::error_code ec;
        auto p=std::filesystem::canonical(raw,ec);
        if(ec)return;
        auto root=std::filesystem::canonical(cache_root,ec);
        if(ec)return;
        auto it=p.begin(),base=root.begin();
        for(;base!=root.end();++base,++it)if(it==p.end()||*base!=*it)return;
        if(it==p.end())return;
        cache_fd=open(p.c_str(),O_RDONLY|O_NOFOLLOW|O_NONBLOCK|O_CLOEXEC);
        if(cache_fd>=0){
            struct stat st{};
            if(fstat(cache_fd,&st)!=0||!S_ISREG(st.st_mode))close_cache();
        }
    }
    void record_bytes(size_t n,bool direct) {
        if(bytes.fetch_add(n)==0)
            first_block_ms=std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now()-created).count();
        if(direct)direct_bytes.fetch_add(n);
    }
    bool write_all(int fd,const char* data,size_t n) {
        auto deadline=std::chrono::steady_clock::now()+8s;
        while(n&&!stop) {
            ssize_t k=send(fd,data,n,MSG_NOSIGNAL|MSG_DONTWAIT);
            if(k<0&&errno==EINTR)continue;
            if(k<0&&(errno==EAGAIN||errno==EWOULDBLOCK)){
                if(std::chrono::steady_clock::now()>=deadline){write_failures.fetch_add(1);note("socket write timeout");return false;}
                pollfd p{fd,POLLOUT,0};poll(&p,1,100);continue;
            }
            if(k<=0){write_failures.fetch_add(1);return false;}
            data+=k;n-=static_cast<size_t>(k);
            deadline=std::chrono::steady_clock::now()+8s;
        }
        return n==0;
    }
    bool write_all(int fd,const std::string& s){return write_all(fd,s.data(),s.size());}
    bool peer_gone(int fd) {
        pollfd p{fd,POLLIN,0};int n=poll(&p,1,0);
        if(n>0 && (p.revents&(POLLHUP|POLLERR|POLLNVAL)))return true;
        if(n>0 && (p.revents&POLLIN)) {
            char c;return recv(fd,&c,1,MSG_PEEK|MSG_DONTWAIT)==0;
        }
        return false;
    }
    void request_window(int64_t start) {
        windows.fetch_add(1);last_request=std::chrono::steady_clock::now();
        window_start=start;window_end=start+std::min(window,total-start);
        note("download window "+std::to_string(window_start)+"-"+std::to_string(window_end-1));
        td.send(J{{"@type","downloadFile"},{"file_id",file},{"priority",32},
            {"offset",start},{"limit",window_end-start},{"synchronous",false}});
    }
    int64_t prefix(int64_t offset) {
        prefix_queries.fetch_add(1);
        auto r=td.ask(J{{"@type","getFileDownloadedPrefixSize"},{"file_id",file},{"offset",offset}},2500ms);
        return kind(r)=="fileDownloadedPrefixSize"?r.value("size",int64_t(0)):0;
    }
    void empty_response(int fd,const std::string& status,const std::string& extra={}) {
        write_all(fd,"HTTP/1.1 "+status+"\r\nConnection: close\r\nContent-Length: 0\r\n"+extra+"\r\n");
    }
    void handle(int fd) {
        timeval tm{2,0};
        setsockopt(fd,SOL_SOCKET,SO_RCVTIMEO,&tm,sizeof(tm));
        setsockopt(fd,SOL_SOCKET,SO_SNDTIMEO,&tm,sizeof(tm));
        std::string header;std::array<char,2048> buf{};
        while(header.find("\r\n\r\n")==std::string::npos && header.size()<16384&&!stop){
            auto n=recv(fd,buf.data(),buf.size(),0);
            if(n<=0)return;
            header.append(buf.data(),static_cast<size_t>(n));
        }
        auto end=header.find("\r\n\r\n");
        if(end==std::string::npos){empty_response(fd,"400 Bad Request");return;}
        std::istringstream lines(header.substr(0,end));
        std::string method,resource,protocol,line;
        if(!std::getline(lines,line))return;
        std::istringstream first(line);
        first>>method>>resource>>protocol;
        if(resource!=path){empty_response(fd,"404 Not Found");return;}
        if(method!="GET"&&method!="HEAD"){empty_response(fd,"405 Method Not Allowed","Allow: GET, HEAD\r\n");return;}
        std::string range_value;bool seen=false;
        while(std::getline(lines,line)) {
            if(!line.empty()&&line.back()=='\r')line.pop_back();
            auto colon=line.find(':');if(colon==std::string::npos)continue;
            if(lower(line.substr(0,colon))=="range"){
                if(seen){empty_response(fd,"400 Bad Request");return;}seen=true;
                auto i=line.find_first_not_of(" \t",colon+1);
                if(i==std::string::npos){empty_response(fd,"400 Bad Request");return;}
                auto z=line.find_last_not_of(" \t");
                range_value=line.substr(i,z-i+1);
            }
        }
        auto r=range(range_value,total);
        if(!r){empty_response(fd,"416 Range Not Satisfiable","Content-Range: bytes */"+std::to_string(total)+"\r\n");return;}
        auto len=r->end-r->start+1;
        std::string response=std::string("HTTP/1.1 ")+(r->partial?"206 Partial Content":"200 OK")+
            "\r\nConnection: close\r\nAccept-Ranges: bytes\r\nContent-Type: application/octet-stream\r\nContent-Length: "+std::to_string(len)+"\r\n";
        if(r->partial)response+="Content-Range: bytes "+std::to_string(r->start)+"-"+std::to_string(r->end)+"/"+std::to_string(total)+"\r\n";
        if(!write_all(fd,response+"\r\n")||method=="HEAD")return;
        requests.fetch_add(1);
        int64_t pos=r->start,verified_end=pos;
        close_cache();
        auto last_progress=std::chrono::steady_clock::now();
        std::array<char,chunk> buffer{};
        // A new HTTP range is independent of the last verified span.
        note("GET "+std::to_string(r->start)+"-"+std::to_string(r->end));
        if(window_start<0)request_window(pos);
        while(!stop&&pos<=r->end&&!peer_gone(fd)) {
            if(pos>=verified_end){
                auto available=std::clamp<int64_t>(prefix(pos),0,total-pos);
                verified_end=pos+available;
                if(available>0)open_cache();
            }
            auto available=verified_end-pos;
            auto now=std::chrono::steady_clock::now();
            if(stop||peer_gone(fd))break;
            if(available<=0) {
                if(pos<window_start||pos>=window_end||now-last_request>4s){
                    request_window(pos);last_request=now;
                }
                if(now-last_progress>40s){note("download wait timeout");break;}
                wait_polls.fetch_add(1);
                std::this_thread::sleep_for(100ms);continue;
            }
            // Start the next window only once the remaining old bytes are known
            // to be available. The file stays cached locally until playback ends.
            if(window_end>0 && window_end<total && pos>=window_end-2*1024*1024 &&
                available>=window_end-pos && pos<window_end) {
                request_window(window_end);last_request=now;
            }
            auto n=std::min<int64_t>({available,static_cast<int64_t>(chunk),r->end-pos+1});
            // POSIX reads avoid serializing media into JSON/base64.
            // Never read beyond TDLib's confirmed contiguous byte prefix.
            if(cache_fd>=0){
                ssize_t got;
                do{got=pread(cache_fd,buffer.data(),static_cast<size_t>(n),static_cast<off_t>(pos));}while(got<0&&errno==EINTR);
                if(got>0){
                    if(!write_all(fd,buffer.data(),static_cast<size_t>(got)))break;
                    pos+=got;record_bytes(static_cast<size_t>(got),true);
                    last_progress=std::chrono::steady_clock::now();continue;
                }
                close_cache();
            }
            fallback_reads.fetch_add(1);
            auto part=td.ask(J{{"@type","readFilePart"},{"file_id",file},{"offset",pos},{"count",n}},4000ms);
            auto data=kind(part)=="data"?unb64(part.value("data",std::string())):std::vector<unsigned char>{};
            if(data.empty()||data.size()>static_cast<size_t>(n)){
                if(std::chrono::steady_clock::now()-last_progress>40s)break;
                verified_end=pos;wait_polls.fetch_add(1);
                std::this_thread::sleep_for(100ms);continue;
            }
            if(!write_all(fd,reinterpret_cast<const char*>(data.data()),data.size()))break;
            pos+=static_cast<int64_t>(data.size());
            record_bytes(data.size(),false);last_progress=std::chrono::steady_clock::now();
        }
        note("GET finished at "+std::to_string(pos)+" expected "+std::to_string(r->end+1));
    }
    void loop(){
        while(!stop) {
            pollfd p{listener,POLLIN,0};
            if(poll(&p,1,200)<=0)continue;
            if(stop)break;
            int fd=accept4(listener,nullptr,nullptr,SOCK_CLOEXEC);
            if(fd<0)continue;
            try{handle(fd);}catch(...){}
            close_cache();close(fd);
        }
    }
public:
    std::atomic<uint64_t> bytes{0},direct_bytes{0},fallback_reads{0},prefix_queries{0},
        requests{0},windows{0},wait_polls{0},write_failures{0};
    std::atomic<int64_t> first_block_ms{-1};
    Stream(Td& t,int id,int64_t size,const std::filesystem::path& trace_path={}):td(t),file(id),total(size),cache_root(t.files_directory()) {
        if(!trace_path.empty())trace.open(trace_path,std::ios::trunc);
        if(total<=0)throw std::runtime_error("Unknown file size");
        listener=socket(AF_INET,SOCK_STREAM|SOCK_CLOEXEC,0);
        if(listener<0)throw std::runtime_error("Local socket unavailable");
        sockaddr_in a{};a.sin_family=AF_INET;a.sin_addr.s_addr=htonl(INADDR_LOOPBACK);
        socklen_t len=sizeof(a);
        if(bind(listener,reinterpret_cast<sockaddr*>(&a),sizeof(a))||
            listen(listener,4)||getsockname(listener,reinterpret_cast<sockaddr*>(&a),&len)) {
            close(listener);throw std::runtime_error("Local playback server unavailable");
        }
        port=ntohs(a.sin_port);
        try{worker=std::thread([this]{loop();});}
        catch(...){close(listener);throw;}
    }
    std::string url() const{return "http://127.0.0.1:"+std::to_string(port)+path;}
    ~Stream(){
        stop=true;shutdown(listener,SHUT_RDWR);
        if(worker.joinable())worker.join();
        close(listener);close_cache();
        td.send(J{{"@type","cancelDownloadFile"},{"file_id",file},{"only_if_pending",false}});
        // Deletes only the local copy in Relay's own TDLib files directory.
        td.send(J{{"@type","deleteFile"},{"file_id",file}});
    }
};
}
