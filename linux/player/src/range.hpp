#pragma once
#include <algorithm>
#include <cstdint>
#include <limits>
#include <optional>
#include <string_view>

namespace relay {
struct Range { std::int64_t start, end; bool partial; };
inline std::optional<std::int64_t> decimal(std::string_view s) {
    if (s.empty()) return std::nullopt;
    std::int64_t n = 0;
    for (char c : s) {
        if (c < '0' || c > '9' || n > (std::numeric_limits<std::int64_t>::max()-(c-'0'))/10)
            return std::nullopt;
        n = n*10 + c-'0';
    }
    return n;
}
inline std::optional<Range> range(std::string_view s, std::int64_t total) {
    if (total <= 0) return std::nullopt;
    if (s.empty()) return Range{0,total-1,false};
    if (s.substr(0,6)!="bytes=" || s.find(',')!=std::string_view::npos) return std::nullopt;
    s.remove_prefix(6);
    auto dash=s.find('-');
    if (dash==std::string_view::npos) return std::nullopt;
    auto first=s.substr(0,dash),last=s.substr(dash+1);
    if (first.empty()) {
        auto n=decimal(last);
        if (!n || !*n) return std::nullopt;
        return Range{total-std::min(total,*n),total-1,true};
    }
    auto a=decimal(first);
    auto b=last.empty()?std::optional<std::int64_t>(total-1):decimal(last);
    if (!a || !b || *a>=total || *b<*a) return std::nullopt;
    return Range{*a,std::min(*b,total-1),true};
}
}
