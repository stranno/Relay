#include "stream.hpp"
#include <cassert>
#include <iostream>
using namespace relay;

static std::string http(const std::string &url,const std::string &method,const std::string &range_header="",bool wrong=false){
    auto port_pos=url.find(':',7);assert(port_pos!=std::string::npos);
    auto path_pos=url.find('/',port_pos);assert(path_pos!=std::string::npos);
    int port=std::stoi(url.substr(port_pos+1,path_pos-port_pos-1));
    std::string path=wrong?"/invalid":url.substr(path_pos);
    int fd=socket(AF_INET,SOCK_STREAM,0);assert(fd>=0);
    sockaddr_in a{};a.sin_family=AF_INET;a.sin_port=htons(port);a.sin_addr.s_addr=htonl(INADDR_LOOPBACK);
    assert(connect(fd,reinterpret_cast<sockaddr*>(&a),sizeof(a))==0);
    timeval tm{5,0};setsockopt(fd,SOL_SOCKET,SO_RCVTIMEO,&tm,sizeof(tm));
    std::string req=method+" "+path+" HTTP/1.1\r\nHost: localhost\r\n"+(range_header.empty()?"":"Range: "+range_header+"\r\n")+"\r\n";
    assert(send(fd,req.data(),req.size(),0)==static_cast<ssize_t>(req.size()));
    std::string out;char buf[8192];
    while(true){auto n=recv(fd,buf,sizeof(buf),0);assert(n>=0);if(!n)break;out.append(buf,n);}
    close(fd);return out;
}
int main(int argc,char** argv){
    assert(argc==2);
    char path[]="/tmp/relay-stream-test-XXXXXX";assert(mkdtemp(path));
    {
        Td td(argv[1],path);
        auto local=std::filesystem::path(path)/"files"/"test-media";
        auto outside=std::filesystem::path(path)/"outside-cache";
        for(auto p:{local,outside}){
            std::ofstream out(p,std::ios::binary);
            for(size_t i=0;i<1048576;++i)out.put(static_cast<char>(i%251));
        }
        setenv("RELAY_TEST_LOCAL_FILE",local.c_str(),1);
        setenv("RELAY_TEST_OUTSIDE_FILE",outside.c_str(),1);
        {
            Stream stream(td,1,1048576);
            auto url=stream.url();
            auto r=http(url,"HEAD","bytes=-10");
            assert(r.find("206 Partial Content")!=std::string::npos);
            assert(r.find("Content-Range: bytes 1048566-1048575/1048576")!=std::string::npos);
            assert(r.substr(r.find("\r\n\r\n")+4).empty());
            r=http(url,"GET","bytes=4096-409599");
            assert(r.find("206 Partial Content")!=std::string::npos);
            auto body=r.substr(r.find("\r\n\r\n")+4);
            assert(body.size()==409600-4096);
            for(size_t i=0;i<body.size();++i)assert(static_cast<unsigned char>(body[i])==(i+4096)%251);
            r=http(url,"GET","bytes=1048576-");assert(r.find("416 Range Not Satisfiable")!=std::string::npos);
            r=http(url,"GET","",true);assert(r.find("404 Not Found")!=std::string::npos);
            r=http(url,"GET","bytes=0-31");body=r.substr(r.find("\r\n\r\n")+4);
            assert(body.size()==32);for(size_t i=0;i<body.size();++i)assert(static_cast<unsigned char>(body[i])==i);
            assert(stream.direct_bytes==409600-4096+32);
            assert(stream.fallback_reads==0);
            assert(stream.prefix_queries<=3);
        }
        for(int file:{2,3,4}){
            Stream stream(td,file,1048576);
            auto r=http(stream.url(),"GET","bytes=4096-204799");
            auto body=r.substr(r.find("\r\n\r\n")+4);
            assert(body.size()==204800-4096);
            for(size_t i=0;i<body.size();++i)assert(static_cast<unsigned char>(body[i])==(i+4096)%251);
            if(file==4){
                assert(stream.direct_bytes==body.size());
                assert(stream.prefix_queries>=4);
                assert(stream.fallback_reads==0);
            }else{
                assert(stream.direct_bytes==0);assert(stream.fallback_reads>0);
            }
        }
    }
    std::filesystem::remove_all(path);
    std::cout<<"PASS: simulated TDLib, real loopback socket, byte ranges, direct file access, short verified prefixes, refused outside-cache path, Base64 fallback, 416 and token guard\n";
}
