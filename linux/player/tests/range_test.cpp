#include "range.hpp"
#include <cassert>
#include <iostream>
using relay::range;
int main() {
    auto r=range("",8589934592LL); assert(r && r->start==0 && r->end==8589934591LL && !r->partial);
    r=range("bytes=4294967296-",8589934592LL); assert(r && r->start==4294967296LL && r->end==8589934591LL && r->partial);
    r=range("bytes=5-12",10); assert(r && r->start==5 && r->end==9);
    r=range("bytes=-4",10); assert(r && r->start==6 && r->end==9);
    r=range("bytes=-20",10); assert(r && r->start==0 && r->end==9);
    assert(!range("bytes=10-",10)); assert(!range("bytes=3-2",10));
    assert(!range("bytes=0-1,4-5",10)); assert(!range("bytes=-0",10));
    assert(!range("bytes=9223372036854775808-",10)); assert(!range("garbage",10));
    assert(!range("",0));
    std::cout<<"PASS: range parser including offsets above 4 GiB\n";
}
