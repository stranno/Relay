#pragma once
#include "td.hpp"
#include <algorithm>
#include <set>
#include <cctype>
namespace relay {
struct Row {
    std::string label;
    int64_t chat=0,topic=0,group=0;
    int file=0;
    int64_t size=0;
};
struct Page {
    std::string title,notice;
    std::vector<Row> rows;
};
inline std::string human_size(int64_t n) {
    if(n>=1073741824LL) return std::to_string(n/1073741824LL)+"."+std::to_string((n%1073741824LL)*10/1073741824LL)+" GiB";
    return std::to_string(n/1048576)+" MiB";
}
inline bool video_name(std::string name) {
    for(char& c:name)c=static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    auto pos=name.rfind('.'); if(pos==std::string::npos)return false;
    static const std::set<std::string> ex={".mp4",".mkv",".avi",".mov",".webm",".m4v",".ts",".m2ts",".mpg",".mpeg",".flv",".wmv"};
    return ex.count(name.substr(pos))!=0;
}
inline Page chats(Td& td) {
    Page p{"Chats","A: open   B: exit   X: refresh",{}};
    auto list=obj("chatListMain");
    td.ask(J{{"@type","loadChats"},{"chat_list",list},{"limit",100}},12000ms);
    auto result=td.ask(J{{"@type","getChats"},{"chat_list",list},{"limit",100}});
    if(kind(result)!="chats"){p.notice="Could not list chats; X: retry";return p;}
    int failures=0;
    for(auto& id:result["chat_ids"]) {
        auto c=td.ask(J{{"@type","getChat"},{"chat_id",id}},2000ms);
        if(kind(c)!="chat"){if(++failures>=3)break;continue;}
        failures=0;
        auto t=c.value("type",J::object());
        if(kind(t)=="chatTypeSecret")continue;
        Row row;row.label=c.value("title",std::string("Chat"));row.chat=c.value("id",int64_t(0));
        if(kind(t)=="chatTypeSupergroup")row.group=t.value("supergroup_id",int64_t(0));
        p.rows.push_back(std::move(row));
    }
    if(p.rows.empty())p.notice="No chats loaded; X: retry";
    return p;
}
inline Page videos(Td& td,const Row& row) {
    Page p{row.label,"A: play   B: back   X: refresh",{}};
    std::set<int> seen;
    J topic=row.topic?J{{"@type","messageTopicForum"},{"forum_topic_id",row.topic}}:J();
    for(const char* filter:{"searchMessagesFilterVideo","searchMessagesFilterDocument"}) {
        auto found=td.ask(J{{"@type","searchChatMessages"},{"chat_id",row.chat},{"topic_id",topic},
            {"query",""},{"sender_id",nullptr},{"from_message_id",0},{"offset",0},{"limit",100},
            {"filter",obj(filter)}},12000ms);
        if(kind(found)!="foundChatMessages")continue;
        for(auto& m:found["messages"]) {
            auto content=m.value("content",J::object());auto typ=kind(content);
            J media, f;
            if(typ=="messageVideo"){media=content.at("video");f=media.at("video");}
            else if(typ=="messageDocument"){
                media=content.at("document");
                if(!video_name(media.value("file_name",std::string())))continue;
                f=media.at("document");
            } else continue;
            int id=f.value("id",0);auto size=f.value("size",int64_t(0));
            if(!id||size<=0||!seen.insert(id).second)continue;
            Row v;v.label=media.value("file_name",std::string());
            if(v.label.empty())v.label="Video "+std::to_string(id);
            v.label+="  ["+human_size(size)+"]";v.file=id;v.size=size;
            p.rows.push_back(std::move(v));
        }
    }
    if(p.rows.empty())p.notice="No supported individual videos in the first results";
    return p;
}
inline Page open_chat(Td& td,const Row& row) {
    if(row.group) {
        auto group=td.ask(J{{"@type","getSupergroup"},{"supergroup_id",row.group}});
        if(kind(group)=="supergroup"&&group.value("is_forum",false)) {
            auto list=td.ask(J{{"@type","getForumTopics"},{"chat_id",row.chat},{"query",""},
                {"icon_custom_emoji_id","0"},{"exclude_open",false},{"exclude_closed",false},
                {"offset_date",0},{"offset_message_id",0},{"offset_forum_topic_id",0},{"limit",100}},12000ms);
            if(kind(list)=="forumTopics") {
                Page p{row.label,"A: open topic   B: back",{}};
                Row all=row;all.group=0;all.label="All videos";p.rows.push_back(std::move(all));
                for(auto& t:list["topics"]) {
                    auto info=t.value("info",J::object());Row r;
                    r.chat=row.chat;r.topic=info.value("forum_topic_id",int64_t(0));
                    r.label=info.value("name",std::string("Topic"));
                    if(r.topic)p.rows.push_back(std::move(r));
                }
                return p;
            }
        }
    }
    return videos(td,row);
}
}
