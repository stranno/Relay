#include <nlohmann/json.hpp>
#include <mutex>
#include <condition_variable>
#include <deque>
#include <chrono>
#include <string>
#include <cstdint>
#include <cstdlib>
#include <algorithm>
using J=nlohmann::json;
static std::mutex mu;
static std::condition_variable cv;
static std::deque<std::string> pending;
static bool downloaded=false;
static constexpr int64_t total=1048576;
static std::string bytes64(int64_t start,int64_t count) {
    static const char a[]="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    std::string out;
    for(int64_t i=0;i<count;i+=3) {
        unsigned n=unsigned((start+i)%251)<<16;
        if(i+1<count)n|=unsigned((start+i+1)%251)<<8;
        if(i+2<count)n|=unsigned((start+i+2)%251);
        out+=a[(n>>18)&63];out+=a[(n>>12)&63];
        out+=i+1<count?a[(n>>6)&63]:'=';
        out+=i+2<count?a[n&63]:'=';
    }
    return out;
}
extern "C" int td_create_client_id(){return 1;}
extern "C" const char* td_execute(const char*){return "{\"@type\":\"ok\"}";}
extern "C" void td_send(int,const char* request){
    auto j=J::parse(request);auto t=j.value("@type",std::string());J r={{"@type","ok"}};
    std::lock_guard<std::mutex> l(mu);
    if(t=="getAuthorizationState")r={{"@type","updateAuthorizationState"},{"authorization_state",{{"@type","authorizationStateReady"}}}};
    else if(t=="downloadFile")downloaded=true;
    else if(t=="getFile"){
        int file=j.value("file_id",0);
        const char* local=std::getenv(file==3?"RELAY_TEST_OUTSIDE_FILE":"RELAY_TEST_LOCAL_FILE");
        r={{"@type","file"},{"id",file},{"local",{{"path",file==2||!local?"":local}}}};
    }
    else if(t=="getFileDownloadedPrefixSize"){
        auto available=downloaded?total-j.value("offset",int64_t(0)):0;
        // File 4 only advertises a short contiguous prefix at a time.
        if(j.value("file_id",0)==4)available=std::min<int64_t>(available,65536);
        r={{"@type","fileDownloadedPrefixSize"},{"size",available}};
    }
    else if(t=="readFilePart"){
        auto offset=j.value("offset",int64_t(0)),n=j.value("count",int64_t(0));
        if(downloaded&&offset>=0&&n>0&&offset+n<=total)r={{"@type","data"},{"data",bytes64(offset,n)}};
        else r={{"@type","error"},{"code",400}};
    }else if(t=="close")r={{"@type","updateAuthorizationState"},{"authorization_state",{{"@type","authorizationStateClosed"}}}};
    if(j.contains("@extra"))r["@extra"]=j["@extra"];
    pending.push_back(r.dump());cv.notify_all();
}
extern "C" const char* td_receive(double timeout){
    static thread_local std::string result;
    std::unique_lock<std::mutex> l(mu);
    if(!cv.wait_for(l,std::chrono::duration<double>(timeout),[]{return !pending.empty();}))return nullptr;
    result=std::move(pending.front());pending.pop_front();return result.c_str();
}
