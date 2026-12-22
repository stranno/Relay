#include "browse.hpp"
#include "stream.hpp"
#include <SDL2/SDL.h>
#include <SDL2/SDL_ttf.h>
#include <qrencode.h>
#include <spawn.h>
#include <sys/wait.h>
#include <sys/un.h>
#include <signal.h>
#include <iostream>

extern char **environ;
using namespace relay;
namespace {
enum class Key{None,Up,Down,Left,Right,A,B,X,Y,Start};
struct Controls {
    SDL_GameController* ctrl=nullptr;SDL_Joystick* joy=nullptr;
    int xdir=0,ydir=0;
    Controls(){
        SDL_SetHint(SDL_HINT_JOYSTICK_ALLOW_BACKGROUND_EVENTS,"1");
        if(SDL_Init(SDL_INIT_EVENTS|SDL_INIT_JOYSTICK|SDL_INIT_GAMECONTROLLER))
            throw std::runtime_error("SDL input initialization failed");
        for(int i=0;i<SDL_NumJoysticks();++i) if(SDL_IsGameController(i)){
            ctrl=SDL_GameControllerOpen(i);if(ctrl)break;
        }
        if(!ctrl&&SDL_NumJoysticks()>0)joy=SDL_JoystickOpen(0);
    }
    ~Controls(){if(ctrl)SDL_GameControllerClose(ctrl);if(joy)SDL_JoystickClose(joy);SDL_Quit();}
    Key event(const SDL_Event& e) {
        if(e.type==SDL_QUIT)return Key::B;
        if(e.type==SDL_KEYDOWN){
            switch(e.key.keysym.sym){
                case SDLK_UP:return Key::Up;case SDLK_DOWN:return Key::Down;
                case SDLK_LEFT:return Key::Left;case SDLK_RIGHT:return Key::Right;
                case SDLK_RETURN:case SDLK_SPACE:return Key::A;
                case SDLK_ESCAPE:case SDLK_BACKSPACE:return Key::B;
                case SDLK_x:return Key::X;case SDLK_y:return Key::Y;case SDLK_F1:return Key::Start;
                default:break;
            }
        }
        if(e.type==SDL_CONTROLLERBUTTONDOWN&&ctrl){
            switch(e.cbutton.button){
                case SDL_CONTROLLER_BUTTON_DPAD_UP:return Key::Up;
                case SDL_CONTROLLER_BUTTON_DPAD_DOWN:return Key::Down;
                case SDL_CONTROLLER_BUTTON_DPAD_LEFT:return Key::Left;
                case SDL_CONTROLLER_BUTTON_DPAD_RIGHT:return Key::Right;
                case SDL_CONTROLLER_BUTTON_A:return Key::A;case SDL_CONTROLLER_BUTTON_B:return Key::B;
                case SDL_CONTROLLER_BUTTON_X:return Key::X;case SDL_CONTROLLER_BUTTON_Y:return Key::Y;
                case SDL_CONTROLLER_BUTTON_START:return Key::Start;default:break;
            }
        }
        if(!ctrl&&e.type==SDL_JOYBUTTONDOWN){
            switch(e.jbutton.button){
                case 0:return Key::A;case 1:return Key::B;case 2:return Key::X;case 3:return Key::Y;
                case 7:case 9:return Key::Start;default:break;
            }
        }
        if(!ctrl&&e.type==SDL_JOYHATMOTION){
            if(e.jhat.value&SDL_HAT_UP)return Key::Up;
            if(e.jhat.value&SDL_HAT_DOWN)return Key::Down;
            if(e.jhat.value&SDL_HAT_LEFT)return Key::Left;
            if(e.jhat.value&SDL_HAT_RIGHT)return Key::Right;
        }
        if(!ctrl&&e.type==SDL_JOYAXISMOTION&&(e.jaxis.axis==0||e.jaxis.axis==1)){
            int v=e.jaxis.value<-16000?-1:(e.jaxis.value>16000?1:0);
            int& old=e.jaxis.axis?ydir:xdir;
            if(v==old)return Key::None;
            old=v;
            if(v)return e.jaxis.axis?(v<0?Key::Up:Key::Down):(v<0?Key::Left:Key::Right);
        }
        return Key::None;
    }
};
class Screen {
    SDL_Window* w=nullptr;SDL_Renderer* r=nullptr;TTF_Font* normal=nullptr,*small=nullptr,*large=nullptr;
    std::string font;
public:
    explicit Screen(const std::filesystem::path& app):font((app/"font.ttf").string()){
        if(TTF_Init()) throw std::runtime_error("TTF initialization failed");
        normal=TTF_OpenFont(font.c_str(),21);small=TTF_OpenFont(font.c_str(),16);large=TTF_OpenFont(font.c_str(),26);
        if(!normal||!small||!large)throw std::runtime_error("Font unavailable");
        open();
    }
    ~Screen(){close();if(normal)TTF_CloseFont(normal);if(small)TTF_CloseFont(small);if(large)TTF_CloseFont(large);TTF_Quit();}
    void open() {
        if(SDL_InitSubSystem(SDL_INIT_VIDEO))throw std::runtime_error("SDL video initialization failed");
        w=SDL_CreateWindow("Relay Linux",SDL_WINDOWPOS_CENTERED,SDL_WINDOWPOS_CENTERED,960,540,SDL_WINDOW_FULLSCREEN_DESKTOP|SDL_WINDOW_SHOWN);
        if(!w)throw std::runtime_error("SDL window unavailable");
        r=SDL_CreateRenderer(w,-1,SDL_RENDERER_ACCELERATED);
        if(!r)r=SDL_CreateRenderer(w,-1,SDL_RENDERER_SOFTWARE);
        if(!r)throw std::runtime_error("SDL renderer unavailable");
        SDL_RenderSetLogicalSize(r,960,540);SDL_ShowCursor(SDL_DISABLE);
    }
    bool valid() const{return r!=nullptr;}
    void close() {
        if(r){SDL_DestroyRenderer(r);r=nullptr;}
        if(w){SDL_DestroyWindow(w);w=nullptr;SDL_QuitSubSystem(SDL_INIT_VIDEO);}
    }
    void rect(int x,int y,int width,int height,SDL_Color c){
        SDL_SetRenderDrawColor(r,c.r,c.g,c.b,c.a);SDL_Rect d{x,y,width,height};SDL_RenderFillRect(r,&d);
    }
    void text(const std::string& str,int x,int y,int max=910,int size=0,SDL_Color c={224,229,234,255}) {
        if(str.empty())return;
        auto f=size==1?small:(size==2?large:normal);
        SDL_Surface* surf=TTF_RenderUTF8_Blended(f,str.c_str(),c);if(!surf)return;
        auto tex=SDL_CreateTextureFromSurface(r,surf);
        if(tex){int width=std::min(surf->w,max);SDL_Rect src{0,0,width,surf->h},dst{x,y,width,surf->h};SDL_RenderCopy(r,tex,&src,&dst);SDL_DestroyTexture(tex);}
        SDL_FreeSurface(surf);
    }
    void clear(const std::string& head) {
        SDL_SetRenderDrawColor(r,13,18,24,255);SDL_RenderClear(r);
        rect(0,0,960,55,{25,35,46,255});text("Relay Linux 0.3.0",20,10,480,2);
        text(head,490,15,450,0,{127,208,186,255});
    }
    void present(){SDL_RenderPresent(r);}
    void qr(const std::string& link) {
        QRcode* q=QRcode_encodeString8bit(link.c_str(),0,QR_ECLEVEL_M);
        if(!q){text("Unable to generate QR code",24,180);return;}
        int scale=std::max(1,320/(q->width+8)),side=(q->width+8)*scale;
        int x=(960-side)/2,y=135;
        rect(x,y,side,side,{255,255,255,255});
        for(int a=0;a<q->width;++a)for(int b=0;b<q->width;++b)if(q->data[a*q->width+b]&1)
            rect(x+(b+4)*scale,y+(a+4)*scale,scale,scale,{0,0,0,255});
        QRcode_free(q);
    }
    void page(const Page& p,int selected,const std::string& status,const std::string& footer={}) {
        clear(p.title);
        int start=std::max(0,selected-10);
        for(int i=start;i<(int)p.rows.size()&&i<start+11;++i){
            int y=65+(i-start)*38;
            if(i==selected)rect(10,y-2,940,36,{34,91,79,255});
            text(p.rows[i].label,24,y);
        }
        rect(0,490,960,50,{25,35,46,255});text(footer.empty()?p.notice:footer,20,494,915,1);
        text(status,20,516,915,1,{127,208,186,255});
        present();
    }
};
J ipc(const std::string& sock,J command) {
    int fd=socket(AF_UNIX,SOCK_STREAM|SOCK_CLOEXEC,0);if(fd<0)return error();
    timeval timeout{0,160000};
    setsockopt(fd,SOL_SOCKET,SO_RCVTIMEO,&timeout,sizeof(timeout));
    setsockopt(fd,SOL_SOCKET,SO_SNDTIMEO,&timeout,sizeof(timeout));
    sockaddr_un a{};a.sun_family=AF_UNIX;
    if(sock.size()>=sizeof(a.sun_path)){close(fd);return error();}
    std::copy(sock.begin(),sock.end(),a.sun_path);
    if(connect(fd,reinterpret_cast<sockaddr*>(&a),sizeof(a))){close(fd);return error();}
    std::string payload=J{{"command",command},{"request_id",1}}.dump()+"\n";
    size_t off=0;
    while(off<payload.size()){auto n=send(fd,payload.data()+off,payload.size()-off,MSG_NOSIGNAL);if(n<=0){close(fd);return error();}off+=n;}
    std::string msg;char buf[512];
    while(msg.size()<8192) {
        auto n=recv(fd,buf,sizeof(buf),0);if(n<=0)break;msg.append(buf,n);
        size_t end;
        while((end=msg.find('\n'))!=std::string::npos){
            try{auto j=J::parse(msg.substr(0,end));if(j.value("request_id",0)==1){close(fd);return j;}}catch(...){}
            msg.erase(0,end+1);
        }
    }
    close(fd);return error();
}
std::string getprop(const std::string& sock,const char* key) {
    auto r=ipc(sock,J::array({"get_property",key}));
    if(!r.contains("data"))return "?";
    return r["data"].is_string()?r["data"].get<std::string>():r["data"].dump();
}
std::string play(Td& td,const Row& row,Screen& screen,Controls& controls,const std::filesystem::path& state) {
    Stream server(td,row.file,row.size);
    std::string sock="/tmp/relay-"+hex_token()+".sock";
    std::string log=(state/"playback.log").string();
    std::vector<std::string> args={"mpv","--no-config","--hwdec=auto","--vo=sdl,","--fullscreen",
        "--no-resume-playback","--save-position-on-quit=no","--no-input-terminal","--cache=yes",
        "--cache-secs=8","--demuxer-max-bytes=24MiB","--demuxer-max-back-bytes=4MiB", "--input-ipc-server="+sock,server.url()};
    std::vector<char*> argv;for(auto& a:args)argv.push_back(a.data());argv.push_back(nullptr);
    posix_spawn_file_actions_t actions;
    if(posix_spawn_file_actions_init(&actions))throw std::runtime_error("Cannot initialize MPV launch");
    int rc=posix_spawn_file_actions_addopen(&actions,STDOUT_FILENO,log.c_str(),O_WRONLY|O_CREAT|O_TRUNC|O_NOFOLLOW,0600);
    if(!rc)rc=posix_spawn_file_actions_adddup2(&actions,STDOUT_FILENO,STDERR_FILENO);
    if(rc){posix_spawn_file_actions_destroy(&actions);throw std::runtime_error("Cannot open playback log");}
    screen.close();pid_t child=0;
    rc=posix_spawnp(&child,"mpv",&actions,nullptr,argv.data(),environ);
    posix_spawn_file_actions_destroy(&actions);
    if(rc){screen.open();return "MPV unavailable";}
    auto start=std::chrono::steady_clock::now(),last=start;
    std::string summary="Playing";bool quitting=false;auto quit_at=start;int status=0;
    std::ofstream dbg(state/"playback-dbg.txt",std::ios::trunc);
    while(true) {
        auto reaped=waitpid(child,&status,WNOHANG);
        if(reaped==child)break;
        if(reaped<0 && errno!=EINTR){status=-1;break;}
        SDL_Event e;
        while(SDL_PollEvent(&e)) {
            auto k=controls.event(e);
            if(k==Key::B&&!quitting){ipc(sock,J::array({"quit"}));quitting=true;quit_at=std::chrono::steady_clock::now();}
            else if(k==Key::A)ipc(sock,J::array({"cycle","pause"}));
            else if(k==Key::Left)ipc(sock,J::array({"seek",-10,"relative"}));
            else if(k==Key::Right)ipc(sock,J::array({"seek",10,"relative"}));
            else if(k==Key::X)ipc(sock,J::array({"show-text",summary,4000}));
        }
        auto now=std::chrono::steady_clock::now();
        if(quitting&&now-quit_at>2s)kill(child,SIGTERM);
        if(quitting&&now-quit_at>5s)kill(child,SIGKILL);
        if(now-last>2s&&!quitting){
            summary="DBG | HW: "+getprop(sock,"hwdec-current")+" | dropped: "+getprop(sock,"frame-drop-count")+
                " | streamed: "+human_size(static_cast<int64_t>(server.bytes.load()));
            dbg<<summary<<" pos="<<getprop(sock,"playback-time")<<" avsync="<<getprop(sock,"avsync")<<"\n";
            dbg.flush();last=now;
        }
        std::this_thread::sleep_for(30ms);
    }
    unlink(sock.c_str());
    screen.open();
    return std::string(WIFEXITED(status)&&WEXITSTATUS(status)==0?"Playback finished. ":"Playback stopped. ")+summary;
}
std::string keyboard_chars(bool upper){
    return upper?"ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789!@#$%^&*()-_+=.:/?":"abcdefghijklmnopqrstuvwxyz0123456789!@#$%^&*()-_+=.:/?";
}
}

int main(int argc,char** argv){
    if(argc!=3){std::cerr<<"Usage: relay-linux APP_DIRECTORY STATE_DIRECTORY\n";return 1;}
    try{
        umask(077);
        std::filesystem::path app=argv[1],state=argv[2];
        Controls controls;Screen screen(app);
        Td td(app/"lib/libtdjson.so",state);
        std::vector<Page> pages;std::vector<Row> parents;std::vector<int> selections;
        std::future<Page> task;
        int selected=0,kpos=0;bool running=true,upper=false,started=false,loading=false;
        std::string pwd,footer,previous_auth;
        auto launch=[&](auto fn){loading=true;task=std::async(std::launch::async,std::move(fn));};
        auto refresh=[&]{
            if(pages.empty()||pages.size()==1)launch([&]{return chats(td);});
            else {Row parent=parents.back();launch([&,parent]{return open_chat(td,parent);});}
        };
        bool replacing=false;
        while(running){
            auto auth=td.snapshot();auto typ=kind(auth);
            bool ready=typ=="authorizationStateReady";
            if(ready&&!started){started=true;launch([&]{return chats(td);});}
            if(loading&&task.wait_for(0ms)==std::future_status::ready){
                Page p;
                try{p=task.get();}catch(...){p={"Relay","Request failed; X to retry",{}};}
                if(replacing&&!pages.empty()){pages.back()=std::move(p);}else pages.push_back(std::move(p));
                selected=0;loading=false;replacing=false;footer.clear();
            }
            if(typ!=previous_auth){pwd.clear();kpos=0;previous_auth=typ;}
            SDL_Event e;
            if(SDL_WaitEventTimeout(&e,80)){
                do{
                    auto k=controls.event(e);
                    if(!ready){
                        if(typ=="authorizationStateWaitPassword"){
                            auto keys=keyboard_chars(upper);
                            if(k==Key::Left)kpos=(kpos+(int)keys.size()-1)%keys.size();
                            if(k==Key::Right)kpos=(kpos+1)%keys.size();
                            if(k==Key::Up)kpos=std::max(0,kpos-10);
                            if(k==Key::Down)kpos=std::min((int)keys.size()-1,kpos+10);
                            if(k==Key::X)upper=!upper;
                            if(k==Key::Y&&!pwd.empty())pwd.pop_back();
                            if(k==Key::A&&pwd.size()<128)pwd+=keys[kpos];
                            if(k==Key::Start&&!pwd.empty()){td.password(pwd);pwd.clear();}
                            if(k==Key::B)running=false;
                        }else{
                            if(k==Key::B)running=false;
                            if(k==Key::A&&typ=="authorizationStateWaitPhoneNumber")td.qr();
                        }
                        continue;
                    }
                    if(loading)continue;
                    if(pages.empty())continue;
                    auto &p=pages.back();
                    if(k==Key::Up&&selected>0)--selected;
                    if(k==Key::Down&&selected+1<(int)p.rows.size())++selected;
                    if(k==Key::Left)selected=std::max(0,selected-10);
                    if(k==Key::Right)selected=std::min(std::max(0,(int)p.rows.size()-1),selected+10);
                    if(k==Key::B){
                        if(pages.size()==1){running=false;break;}
                        pages.pop_back();parents.pop_back();selected=selections.back();selections.pop_back();footer.clear();continue;
                    }
                    if(k==Key::X){replacing=true;refresh();continue;}
                    if(k==Key::A&&selected<(int)p.rows.size()){
                        Row row=p.rows[selected];
                        if(row.file){
                            screen.page(p,selected,td.status(),"Opening video... A: pause, B: return, Left/Right: seek, X: DBG");
                            try{footer=play(td,row,screen,controls,state);}
                            catch(...){if(!screen.valid())throw;footer="Playback error; check local log";}
                            SDL_FlushEvents(SDL_FIRSTEVENT,SDL_LASTEVENT);
                        }else{
                            selections.push_back(selected);parents.push_back(row);
                            launch([&,row]{return open_chat(td,row);});
                        }
                    }
                }while(running&&SDL_PollEvent(&e));
            }
            if(!running)break;
            if(ready){
                if(loading||pages.empty()){screen.clear("Telegram");screen.text("Loading...",24,128);screen.text(td.status(),24,480);screen.present();}
                else screen.page(pages.back(),selected,td.status(),footer);
            }else{
                screen.clear("Sign in");
                if(typ=="authorizationStateWaitOtherDeviceConfirmation"){
                    screen.text("Telegram > Settings > Devices > Link Desktop Device",24,72,920,1);
                    screen.qr(auth.value("link",std::string()));
                    screen.text("Scan the QR code on your phone.  B: exit",24,470,920,1);
                }else if(typ=="authorizationStateWaitPassword"){
                    screen.text("Two-step verification   "+std::string(pwd.size(),'*'),24,80);
                    auto keys=keyboard_chars(upper);
                    for(int i=0;i<(int)keys.size();++i){
                        int x=22+(i%10)*90,y=130+(i/10)*50;
                        if(i==kpos)screen.rect(x-4,y-4,82,42,{34,91,79,255});
                        screen.text(std::string(1,keys[i]),x+20,y);
                    }
                    screen.text("A: type  X: case  Y: erase  START: submit  B: exit",24,470,920,1);
                }else{
                    screen.text("Waiting for Telegram authorization...",24,145);
                    screen.text("A: request QR   B: exit",24,182);
                    screen.text(typ,24,220,920,1);
                }
                screen.text(td.status(),24,512,920,1,{127,208,186,255});screen.present();
            }
        }
        if(loading)task.wait();
        return 0;
    } catch(const std::exception& e){std::cerr<<"Relay startup/runtime error: "<<e.what()<<"\n";return 1;}
}
