// PCPlay: reader/writer for KiriKiri "TJS/ns0" data packs (.pbd), the
// unencrypted form only. Plain C++ so it can be unit-tested on its own.
#pragma once
#include <cstdint>
#include <cstring>
#include <stdexcept>
#include <string>
#include <utility>
#include <vector>

namespace pcplay_ns0 {

struct Value {
    enum Type { Void = 0x00, String = 0x02, Int = 0x04, Real = 0x05,
                Array = 0x81, Dict = 0xC1 } type = Void;
    std::u16string str;
    int64_t i = 0;
    double d = 0;
    std::vector<Value> arr;
    std::vector<std::pair<std::u16string, Value>> dict;
};

class Checker {
    uint8_t b[4];
    static void round(uint8_t *b) {
        uint8_t a = b[0] ^ static_cast<uint8_t>(b[0] * 2);
        uint8_t v = a >> 2;
        v ^= b[2];
        v >>= 3;
        v ^= b[2];
        v ^= a;
        b[0] = b[1];
        b[1] = b[2];
        b[2] = v;
    }

public:
    explicit Checker(uint32_t seed) {
        for(int k = 0; k < 4; k++) b[k] = static_cast<uint8_t>(seed >> (8 * k));
    }
    uint8_t next(uint8_t type) {
        if(type == 0) return b[2];
        round(b);
        return b[2];
    }
    uint32_t final() const {
        uint8_t c[4] = { b[0], b[1], b[2], b[3] };
        for(int k = 0; k < 3; k++) round(c);
        std::swap(c[0], c[2]);
        return uint32_t(c[0]) | uint32_t(c[1]) << 8 | uint32_t(c[2]) << 16 |
            uint32_t(c[3]) << 24;
    }
};

class Reader {
    const uint8_t *p;
    size_t n, pos = 16;
    Checker check;
    int depth = 0;

    void need(size_t k) {
        if(k > n - pos) throw std::runtime_error("data pack is truncated");
    }
    uint64_t le(int bytes) {
        need(bytes);
        uint64_t v = 0;
        for(int k = 0; k < bytes; k++) v |= uint64_t(p[pos + k]) << (8 * k);
        pos += bytes;
        return v;
    }
    std::u16string str() {
        uint32_t len = static_cast<uint32_t>(le(4));
        if(len > (n - pos) / 2) throw std::runtime_error("data pack is truncated");
        std::u16string s(len, u'\0');
        for(uint32_t k = 0; k < len; k++)
            s[k] = char16_t(p[pos + 2 * k] | p[pos + 2 * k + 1] << 8);
        pos += size_t(len) * 2;
        return s;
    }
    Value value() {
        if(++depth > 256) throw std::runtime_error("data pack is nested too deeply");
        uint16_t tag = static_cast<uint16_t>(le(2));
        uint8_t type = tag & 0xff;
        if((tag >> 8) != check.next(type))
            throw std::runtime_error("data pack is damaged (check byte)");
        Value v;
        switch(type) {
        case Value::Void: break;
        case Value::String: v.type = Value::String; v.str = str(); break;
        case Value::Int: v.type = Value::Int; v.i = static_cast<int64_t>(le(8)); break;
        case Value::Real: {
            v.type = Value::Real;
            uint64_t raw = le(8);
            std::memcpy(&v.d, &raw, 8);
            break;
        }
        case Value::Array: {
            v.type = Value::Array;
            uint32_t count = static_cast<uint32_t>(le(4));
            if(count > n - pos) throw std::runtime_error("data pack is truncated");
            v.arr.reserve(count);
            for(uint32_t k = 0; k < count; k++) v.arr.push_back(value());
            break;
        }
        case Value::Dict: {
            v.type = Value::Dict;
            uint32_t count = static_cast<uint32_t>(le(4));
            if(count > n - pos) throw std::runtime_error("data pack is truncated");
            v.dict.reserve(count);
            for(uint32_t k = 0; k < count; k++) {
                std::u16string key = str();
                v.dict.emplace_back(std::move(key), value());
            }
            break;
        }
        default: throw std::runtime_error("data pack has an unknown value type");
        }
        --depth;
        return v;
    }

public:
    Reader(const uint8_t *data, size_t size, uint32_t seed) :
        p(data), n(size), check(seed) {}
    Value root() {
        Value v = value();
        if(static_cast<uint32_t>(le(4)) != check.final())
            throw std::runtime_error("data pack is damaged (checksum)");
        return v;
    }
};

// Throws std::runtime_error with a short reason when the data cannot be read.
inline Value decode(const uint8_t *data, size_t size) {
    if(size < 20 || std::memcmp(data, "TJS/", 4) != 0 ||
       std::memcmp(data + 5, "s0\0", 3) != 0)
        throw std::runtime_error("not a data pack");
    const uint32_t seed = uint32_t(data[8]) | uint32_t(data[9]) << 8 |
        uint32_t(data[10]) << 16 | uint32_t(data[11]) << 24;
    const unsigned crypt = data[12] | data[13] << 8;
    const unsigned ivLen = data[14] | data[15] << 8;
    if(data[4] != 'n' || crypt != 0 || ivLen != 0)
        throw std::runtime_error("encrypted or compressed data packs are not supported");
    return Reader(data, size, seed).root();
}

class Writer {
    std::vector<uint8_t> &out;
    Checker check;
    void le(uint64_t v, int bytes) {
        for(int k = 0; k < bytes; k++) out.push_back(static_cast<uint8_t>(v >> (8 * k)));
    }
    void str(const std::u16string &s) {
        le(s.size(), 4);
        for(char16_t c : s) le(c, 2);
    }

public:
    Writer(std::vector<uint8_t> &o, uint32_t seed) : out(o), check(seed) {}
    void value(const Value &v) {
        const uint8_t type = static_cast<uint8_t>(v.type);
        le(uint16_t(check.next(type)) << 8 | type, 2);
        switch(v.type) {
        case Value::Void: break;
        case Value::String: str(v.str); break;
        case Value::Int: le(static_cast<uint64_t>(v.i), 8); break;
        case Value::Real: {
            uint64_t raw;
            std::memcpy(&raw, &v.d, 8);
            le(raw, 8);
            break;
        }
        case Value::Array:
            le(v.arr.size(), 4);
            for(const auto &e : v.arr) value(e);
            break;
        case Value::Dict:
            le(v.dict.size(), 4);
            for(const auto &e : v.dict) {
                str(e.first);
                value(e.second);
            }
            break;
        }
    }
    void finish() { le(check.final(), 4); }
};

inline std::vector<uint8_t> encode(const Value &root, uint32_t seed) {
    std::vector<uint8_t> out = { 'T', 'J', 'S', '/', 'n', 's', '0', 0 };
    for(int k = 0; k < 4; k++) out.push_back(static_cast<uint8_t>(seed >> (8 * k)));
    for(int k = 0; k < 4; k++) out.push_back(0);
    Writer w(out, seed);
    w.value(root);
    w.finish();
    return out;
}

} // namespace pcplay_ns0
