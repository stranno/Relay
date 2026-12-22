#pragma once
#include <nlohmann/json.hpp>
#include <atomic>
#include <chrono>
#include <cerrno>
#include <cstdint>
#include <dlfcn.h>
#include <filesystem>
#include <fstream>
#include <future>
#include <map>
#include <mutex>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>
#include <fcntl.h>
#include <unistd.h>
#include <sys/stat.h>
#include "relay_config.hpp"

namespace relay {
using J=nlohmann::json;
using namespace std::chrono_literals;
inline const char* type_key="@type";
inline std::string kind(const J &j) { return j.is_object()?j.value("@type",std::string()):std::string(); }
inline J obj(const std::string &type) { return J{{"@type",type}}; }
inline J error() { return obj("error"); }
inline std::string b64(const std::vector<unsigned char>& b) {
    static const char a[]="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    std::string out;
    for (size_t i=0;i<b.size();i+=3) {
        unsigned n=unsigned(b[i])<<16;
        if(i+1<b.size()) n|=unsigned(b[i+1])<<8;
        if(i+2<b.size()) n|=b[i+2];
        out+=a[(n>>18)&63]; out+=a[(n>>12)&63];
        out+=i+1<b.size()?a[(n>>6)&63]:'=';
        out+=i+2<b.size()?a[n&63]:'=';
    }
    return out;
}
inline std::vector<unsigned char> unb64(const std::string& in) {
    static const std::string a="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    std::vector<unsigned char> out; unsigned val=0; int bits=0;
    for(char c:in) {
        if(c=='=') break;
        auto at=a.find(c); if(at==std::string::npos) return {};
        val=(val<<6)|unsigned(at); bits+=6;
        if(bits>=8){bits-=8;out.push_back((val>>bits)&255);}
    }
    return out;
}
inline std::vector<unsigned char> random_bytes(size_t n) {
    std::vector<unsigned char> v(n); std::ifstream in("/dev/urandom",std::ios::binary);
    if(!in.read(reinterpret_cast<char*>(v.data()),v.size())) throw std::runtime_error("Random source unavailable");
    return v;
}
inline std::string hex_token() {
    static const char h[]="0123456789abcdef"; std::string s;
    for(auto b:random_bytes(16)){ s+=h[b>>4];s+=h[b&15]; }
    return s;
}
inline std::string session_key(const std::filesystem::path &path) {
    int fd=open(path.c_str(),O_RDONLY|O_NOFOLLOW|O_CLOEXEC);
    if(fd>=0) {
        struct stat st{}; std::vector<unsigned char> key(32);
        bool ok=fstat(fd,&st)==0 && S_ISREG(st.st_mode) && st.st_size==32 && read(fd,key.data(),32)==32;
        close(fd);
        if(!ok) throw std::runtime_error("Invalid session key file");
        return b64(key);
    }
    if(errno!=ENOENT) throw std::runtime_error("Cannot open session key");
    auto key=random_bytes(32);
    fd=open(path.c_str(),O_WRONLY|O_CREAT|O_EXCL|O_NOFOLLOW|O_CLOEXEC,0600);
    if(fd<0) throw std::runtime_error("Cannot create session key");
    bool ok=write(fd,key.data(),32)==32 && fsync(fd)==0;
    close(fd);
    if(!ok){unlink(path.c_str());throw std::runtime_error("Cannot save session key");}
    return b64(key);
}
class Td {
    void* lib=nullptr;
    int (*create_)()=nullptr;
    void (*send_)(int,const char*)=nullptr;
    const char* (*receive_)(double)=nullptr;
    const char* (*execute_)(const char*)=nullptr;
    int client=0;
    std::atomic<bool> run{true},closed{false};
    std::thread poller;
    std::mutex pending_mu,auth_mu;
    std::map<int,std::shared_ptr<std::promise<J>>> pending;
    std::atomic<int> next{1};
    J auth=obj("initial");
    std::string auth_error, connection="Connecting...";
    std::filesystem::path state;
    std::string key;
    template<class T> void symbol(T& f,const char* name) {
        f=reinterpret_cast<T>(dlsym(lib,name));
        if(!f) throw std::runtime_error("TDLib symbol missing");
    }
    void auth_update(const J& a) {
        auto t=kind(a);
        {std::lock_guard<std::mutex> l(auth_mu);auth=a;auth_error.clear();}
        if(t=="authorizationStateWaitTdlibParameters") {
            if(RELAY_API_ID<=0 || std::string(RELAY_API_HASH).empty()) {
                std::lock_guard<std::mutex> l(auth_mu);auth_error="Build has no Telegram application credentials";return;
            }
            send(J{{"@type","setTdlibParameters"},{"use_test_dc",false},
                {"database_directory",(state/"db").string()},{"files_directory",(state/"files").string()},
                {"database_encryption_key",key},{"use_file_database",true},{"use_chat_info_database",true},
                {"use_message_database",true},{"use_secret_chats",false},{"api_id",RELAY_API_ID},
                {"api_hash",RELAY_API_HASH},{"system_language_code","en"},{"device_model","Relay Linux handheld"},
                {"system_version","Linux"},{"application_version","0.3.1"},{"@extra","auth"}});
        } else if(t=="authorizationStateWaitPhoneNumber") {
            qr();
        } else if(t=="authorizationStateClosed") closed=true;
    }
    void receive_loop() {
        while(run && !closed) {
            const char* raw=receive_(0.1);
            if(!raw) continue;
            try {
                auto j=J::parse(raw);
                auto t=kind(j);
                if(t=="updateAuthorizationState") auth_update(j.at("authorization_state"));
                if(t=="updateConnectionState") {
                    std::lock_guard<std::mutex> l(auth_mu);
                    connection=kind(j.at("state"));
                }
                if(j.contains("@extra") && j["@extra"].is_number_integer()) {
                    int id=j["@extra"].get<int>(); std::shared_ptr<std::promise<J>> p;
                    {std::lock_guard<std::mutex> l(pending_mu);auto it=pending.find(id);if(it!=pending.end()){p=it->second;pending.erase(it);}}
                    if(p) p->set_value(std::move(j));
                } else if(j.value("@extra",J())=="auth" && t=="error") {
                    std::lock_guard<std::mutex> l(auth_mu);
                    // Do not log request content, tokens, phone numbers or passwords.
                    auth_error="Authentication error ("+std::to_string(j.value("code",0))+"). Press A to retry.";
                }
            } catch(...) { /* One malformed update must not kill the receive loop. */ }
        }
    }
public:
    Td(const std::filesystem::path &library,const std::filesystem::path &st):state(st) {
        std::filesystem::create_directories(state/"db");
        std::filesystem::create_directories(state/"files");
        key=session_key(state/"session.key");
        lib=dlopen(library.c_str(),RTLD_NOW|RTLD_LOCAL);
        if(!lib) throw std::runtime_error("Cannot load TDLib runtime");
        try {
            symbol(create_,"td_create_client_id");symbol(send_,"td_send");
            symbol(receive_,"td_receive");symbol(execute_,"td_execute");
            execute_("{\"@type\":\"setLogVerbosityLevel\",\"new_verbosity_level\":0}");
            client=create_();
            poller=std::thread([this]{receive_loop();});
            send(obj("getAuthorizationState"));
        } catch(...) {run=false;if(poller.joinable())poller.join();dlclose(lib);throw;}
    }
    Td(const Td&)=delete;
    ~Td(){
        if(client&&!closed) send(obj("close"));
        auto until=std::chrono::steady_clock::now()+5s;
        while(!closed&&std::chrono::steady_clock::now()<until) std::this_thread::sleep_for(50ms);
        run=false; if(poller.joinable())poller.join();
        // TDLib can still own worker threads after a timeout; keep the library mapped until process exit.
    }
    void send(J j){auto s=j.dump();send_(client,s.c_str());}
    J ask(J j,std::chrono::milliseconds wait=6000ms) {
        int id=next.fetch_add(1); j["@extra"]=id;
        auto p=std::make_shared<std::promise<J>>();auto f=p->get_future();
        {std::lock_guard<std::mutex> l(pending_mu);pending.emplace(id,p);}
        send(std::move(j));
        if(f.wait_for(wait)==std::future_status::ready) return f.get();
        {std::lock_guard<std::mutex> l(pending_mu);pending.erase(id);}
        return error();
    }
    std::filesystem::path files_directory() const {return state/"files";}
    J snapshot(){std::lock_guard<std::mutex> l(auth_mu);return auth;}
    std::string status(){std::lock_guard<std::mutex> l(auth_mu);return auth_error.empty()?connection:auth_error;}
    void qr(){send(J{{"@type","requestQrCodeAuthentication"},{"other_user_ids",J::array()},{"@extra","auth"}});}
    void password(const std::string& p){send(J{{"@type","checkAuthenticationPassword"},{"password",p},{"@extra","auth"}});}
};
}
