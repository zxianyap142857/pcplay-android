// PCPlay: Scripts.loadDataPack / Scripts.saveDataPack for KiriKiri games.
// Games such as 犯罪边界 keep character-layer data in .pbd "data packs"
// (format "TJS/ns0", see PcPlayDataPackCore.h). The Windows engine reads
// them through a plugin krkr2 does not have. Only unencrypted packs are
// supported; encrypted ones raise a script error as before.
#include "ncbind.hpp"
#include "StorageIntf.h"
#include "UtilStreams.h"
#include "tjsDictionary.h"
#include "GraphicsLoaderIntf.h"
#include "LayerBitmapIntf.h"
#include "LayerIntf.h"
#include "PcPlayDataPackCore.h"

#include <cstring>
#include <memory>

#define NCB_MODULE_NAME TJS_W("pcplay_datapack.dll")

namespace {
using pcplay_ns0::Value;

std::u16string ToU16(const ttstr &s) {
    std::u16string out;
    for(const tjs_char *p = s.c_str(); *p; ++p) out.push_back(char16_t(*p));
    return out;
}

ttstr FromU16(const std::u16string &s) {
    std::basic_string<tjs_char> tmp(s.begin(), s.end());
    return ttstr(tmp.c_str());
}

tTJSVariant ToVariant(const Value &v) {
    switch(v.type) {
    case Value::String: return tTJSVariant(FromU16(v.str));
    case Value::Int: return tTJSVariant(static_cast<tTVInteger>(v.i));
    case Value::Real: return tTJSVariant(static_cast<tTVReal>(v.d));
    case Value::Array: {
        iTJSDispatch2 *arr = TJSCreateArrayObject();
        for(size_t k = 0; k < v.arr.size(); k++) {
            tTJSVariant e = ToVariant(v.arr[k]);
            arr->PropSetByNum(TJS_MEMBERENSURE, static_cast<tjs_int>(k), &e, arr);
        }
        tTJSVariant result(arr, arr);
        arr->Release();
        return result;
    }
    case Value::Dict: {
        iTJSDispatch2 *dict = TJSCreateDictionaryObject();
        for(const auto &e : v.dict) {
            tTJSVariant val = ToVariant(e.second);
            ttstr key = FromU16(e.first);
            dict->PropSet(TJS_MEMBERENSURE, key.c_str(), nullptr, &val, dict);
        }
        tTJSVariant result(dict, dict);
        dict->Release();
        return result;
    }
    default: return tTJSVariant();
    }
}

Value FromVariant(const tTJSVariant &var, int depth);

// Collects the members of a Dictionary.
class DictCollector : public tTJSDispatch {
public:
    Value *out;
    int depth;
    DictCollector(Value *o, int d) : out(o), depth(d) {}
    tjs_error FuncCall(tjs_uint32, const tjs_char *, tjs_uint32 *,
                       tTJSVariant *result, tjs_int numparams,
                       tTJSVariant **param, iTJSDispatch2 *) override {
        if(numparams > 2 && !(param[1]->AsInteger() & TJS_HIDDENMEMBER))
            out->dict.emplace_back(ToU16(ttstr(*param[0])),
                                   FromVariant(*param[2], depth + 1));
        if(result) *result = (tjs_int)1;
        return TJS_S_OK;
    }
};

Value FromVariant(const tTJSVariant &var, int depth) {
    Value v;
    if(depth > 256)
        TVPThrowExceptionMessage(TJS_W("saveDataPack: data is nested too deeply"));
    switch(var.Type()) {
    case tvtString: v.type = Value::String; v.str = ToU16(ttstr(var)); break;
    case tvtInteger: v.type = Value::Int; v.i = var.AsInteger(); break;
    case tvtReal: v.type = Value::Real; v.d = var.AsReal(); break;
    case tvtObject: {
        tTJSVariantClosure clo = var.AsObjectClosureNoAddRef();
        if(!clo.Object) break;
        if(clo.IsInstanceOf(0, nullptr, nullptr, TJS_W("Array"), nullptr) ==
           TJS_S_TRUE) {
            v.type = Value::Array;
            tTJSVariant count;
            clo.PropGet(0, TJS_W("count"), nullptr, &count, nullptr);
            const tjs_int n = static_cast<tjs_int>(count.AsInteger());
            for(tjs_int k = 0; k < n; k++) {
                tTJSVariant e;
                clo.PropGetByNum(0, k, &e, nullptr);
                v.arr.push_back(FromVariant(e, depth + 1));
            }
        } else if(clo.IsInstanceOf(0, nullptr, nullptr, TJS_W("Dictionary"),
                                   nullptr) == TJS_S_TRUE) {
            v.type = Value::Dict;
            auto *collector = new DictCollector(&v, depth);
            tTJSVariantClosure cb(collector, nullptr);
            clo.Object->EnumMembers(TJS_IGNOREPROP, &cb, clo.Object);
            collector->Release();
        }
        break;
    }
    default: break; // void, octet: stored as void
    }
    return v;
}

bool IsPicture(const tTJSVariantOctet *oct) {
    if(!oct || oct->GetLength() < 8) return false;
    const tjs_uint8 *d = oct->GetData();
    return (d[0] == 0xFF && d[1] == 0xD8) ||
           (d[0] == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G');
}

// Collects the first picture octet among a dictionary's members.
class ThumbFinder : public tTJSDispatch {
public:
    tTJSVariantOctet *found = nullptr;
    tjs_error FuncCall(tjs_uint32, const tjs_char *, tjs_uint32 *,
                       tTJSVariant *result, tjs_int numparams,
                       tTJSVariant **param, iTJSDispatch2 *) override {
        if(numparams >= 3 && !found && param[2]->Type() == tvtOctet &&
           IsPicture(param[2]->AsOctetNoAddRef()))
            found = param[2]->AsOctetNoAddRef();
        if(result) *result = (tjs_int)1;
        return TJS_S_OK;
    }
};

// saveDataPack's third argument: a picture octet, or options holding one.
void AppendThumbnail(const tTJSVariant &opt, std::vector<uint8_t> &out) {
    tTJSVariantOctet *thumb = nullptr;
    if(opt.Type() == tvtOctet) {
        if(IsPicture(opt.AsOctetNoAddRef())) thumb = opt.AsOctetNoAddRef();
    } else if(opt.Type() == tvtObject && opt.AsObjectNoAddRef()) {
        ThumbFinder finder;
        tTJSVariantClosure clo(&finder, nullptr);
        iTJSDispatch2 *dict = opt.AsObjectNoAddRef();
        dict->EnumMembers(TJS_IGNOREPROP, &clo, dict);
        thumb = finder.found;
    }
    if(thumb)
        out.insert(out.end(), thumb->GetData(), thumb->GetData() + thumb->GetLength());
}

// Where the pack starts: 0, or just after a thumbnail picture.
size_t PackStart(const std::vector<uint8_t> &data) {
    static const uint8_t magic[8] = {'T', 'J', 'S', '/', 'n', 's', '0', 0};
    if(data.size() >= 4 && std::memcmp(data.data(), "TJS/", 4) == 0) return 0;
    for(size_t i = 0; i + sizeof(magic) <= data.size(); ++i)
        if(std::memcmp(data.data() + i, magic, sizeof(magic)) == 0) return i;
    return 0;
}

ttstr PlacedName(const ttstr &name) {
    ttstr placed = TVPGetPlacedPath(name);
    return placed.IsEmpty() ? name : placed;
}
} // namespace

struct PcPlayDataPack {
    // loadDataPack(storage or octet [, options]) -> Dictionary / Array
    static tjs_error load(tTJSVariant *result, tjs_int numparams,
                          tTJSVariant **param, iTJSDispatch2 *) {
        if(numparams < 1) return TJS_E_BADPARAMCOUNT;
        if(numparams > 1 && param[1]->Type() == tvtObject &&
           param[1]->AsObjectNoAddRef()) {
            tTJSVariant iv;
            param[1]->AsObjectClosureNoAddRef().PropGet(
                0, TJS_W("outeriv"), nullptr, &iv, nullptr);
            if(iv.Type() != tvtVoid)
                TVPThrowExceptionMessage(
                    TJS_W("loadDataPack: encrypted data packs are not supported"));
        }
        std::vector<uint8_t> data;
        if(param[0]->Type() == tvtOctet) {
            tTJSVariantOctet *oct = param[0]->AsOctetNoAddRef();
            if(oct) data.assign(oct->GetData(), oct->GetData() + oct->GetLength());
        } else {
            const ttstr name = PlacedName(ttstr(*param[0]));
            std::unique_ptr<tTJSBinaryStream> stream(
                TVPCreateStream(name, TJS_BS_READ));
            const tjs_uint64 size = stream->GetSize();
            if(size > 256u * 1024 * 1024)
                TVPThrowExceptionMessage(TJS_W("loadDataPack: file too large: %1"), name);
            data.resize(static_cast<size_t>(size));
            if(size) stream->ReadBuffer(data.data(), static_cast<tjs_uint>(size));
        }
        Value root;
        try {
            const size_t start = PackStart(data);
            root = pcplay_ns0::decode(data.data() + start, data.size() - start);
        } catch(const std::exception &e) {
            TVPThrowExceptionMessage(TJS_W("loadDataPack: %1"), ttstr(e.what()));
        }
        if(result) *result = ToVariant(root);
        return TJS_S_OK;
    }

    // saveDataPack(storage, data [, mode]) -> Octet of the written pack.
    static tjs_error save(tTJSVariant *result, tjs_int numparams,
                          tTJSVariant **param, iTJSDispatch2 *) {
        if(numparams < 2) return TJS_E_BADPARAMCOUNT;
        const std::vector<uint8_t> pack =
            pcplay_ns0::encode(FromVariant(*param[1], 0), 0x5043504cu);
        // A save is a picture file (the thumbnail) with the pack after it, so
        // the save list can show it as an image. Put the thumbnail first when
        // the game hands one over; loadDataPack skips it again.
        std::vector<uint8_t> out;
        if(numparams > 2) AppendThumbnail(*param[2], out);
        out.insert(out.end(), pack.begin(), pack.end());
        if(param[0]->Type() == tvtString) {
            const ttstr name = TVPNormalizeStorageName(ttstr(*param[0]));
            std::unique_ptr<tTJSBinaryStream> stream(
                TVPCreateStream(name, TJS_BS_WRITE));
            stream->WriteBuffer(out.data(), static_cast<tjs_uint>(out.size()));
        }
        if(result)
            *result = tTJSVariant(out.data(), static_cast<tjs_uint>(out.size()));
        return TJS_S_OK;
    }

    // makeDataPackDigest(data, seed [, salt]) -> Integer.
    // Games store this next to a save as a consistency value. It is a plain
    // deterministic hash (FNV-1a over the packed data, the seed and the salt),
    // not a key and not tied to any protection scheme.
    static tjs_error digest(tTJSVariant *result, tjs_int numparams,
                            tTJSVariant **param, iTJSDispatch2 *) {
        if(numparams < 1) return TJS_E_BADPARAMCOUNT;
        uint32_t h = 2166136261u;
        auto mix = [&h](const uint8_t *p, size_t n) {
            for(size_t i = 0; i < n; ++i) { h ^= p[i]; h *= 16777619u; }
        };
        if(param[0]->Type() == tvtOctet) {
            tTJSVariantOctet *oct = param[0]->AsOctetNoAddRef();
            if(oct) mix(oct->GetData(), oct->GetLength());
        } else if(param[0]->Type() != tvtVoid) {
            const std::vector<uint8_t> packed =
                pcplay_ns0::encode(FromVariant(*param[0], 0), 0x5043504cu);
            mix(packed.data(), packed.size());
        }
        if(numparams > 1 && param[1]->Type() != tvtVoid) {
            const uint32_t seed =
                static_cast<uint32_t>(static_cast<tjs_int64>(*param[1]));
            const uint8_t b[4] = {uint8_t(seed), uint8_t(seed >> 8),
                                  uint8_t(seed >> 16), uint8_t(seed >> 24)};
            mix(b, 4);
        }
        if(numparams > 2 && param[2]->Type() != tvtVoid) {
            const ttstr salt(*param[2]);
            const tjs_char *c = salt.c_str();
            for(tjs_int i = 0; i < salt.GetLen(); ++i) {
                const uint16_t u = static_cast<uint16_t>(c[i]);
                const uint8_t b[2] = {uint8_t(u), uint8_t(u >> 8)};
                mix(b, 2);
            }
        }
        if(result) *result = static_cast<tjs_int64>(h);
        return TJS_S_OK;
    }

    // makeDataPackThumb(layer, ext [, quality [, component]]) -> Octet holding
    // the layer's image encoded as JPEG (default) or PNG, for save thumbnails.
    static tjs_error thumb(tTJSVariant *result, tjs_int numparams,
                           tTJSVariant **param, iTJSDispatch2 *) {
        if(numparams < 1) return TJS_E_BADPARAMCOUNT;
        tTJSNI_BaseLayer *layer = nullptr;
        if(param[0]->Type() == tvtObject) {
            tTJSVariantClosure clo = param[0]->AsObjectClosureNoAddRef();
            if(clo.Object &&
               TJS_FAILED(clo.Object->NativeInstanceSupport(
                   TJS_NIS_GETINSTANCE, tTJSNC_Layer::ClassID,
                   (iTJSNativeInstance **)&layer)))
                layer = nullptr;
        }
        if(!layer || !layer->GetMainImage())
            TVPThrowExceptionMessage(TJS_W("makeDataPackThumb: a layer is required"));
        ttstr ext = TJS_W("jpg");
        if(numparams > 1 && param[1]->Type() == tvtString) {
            ext = ttstr(*param[1]);
            ext.ToLowerCase();
        }
        tjs_int quality = 90;
        if(numparams > 2 && param[2]->Type() != tvtVoid) {
            quality = static_cast<tjs_int>(static_cast<tjs_int64>(*param[2]));
            if(quality < 1) quality = 1;
            if(quality > 100) quality = 100;
        }
        tjs_int component = 0;
        if(numparams > 3 && param[3]->Type() != tvtVoid)
            component = static_cast<tjs_int>(static_cast<tjs_int64>(*param[3]));
        tTVPMemoryStream mem;
        // The JPEG writer reads its options from a metadata dictionary and
        // does not accept a null one, so always pass an empty dictionary.
        iTJSDispatch2 *meta = TJSCreateDictionaryObject();
        try {
            if(ext.StartsWith(TJS_W("png"))) {
                TVPSaveAsPNG(nullptr, &mem, layer->GetMainImage(),
                             ttstr(component == 3 ? TJS_W("png24") : TJS_W("png")), meta);
            } else {
                TVPSaveAsJPG(nullptr, &mem, layer->GetMainImage(),
                             ttstr(TJS_W("jpg")) + ttstr(quality), meta);
            }
        } catch(...) {
            meta->Release();
            throw;
        }
        meta->Release();
        if(result)
            *result = tTJSVariant(
                static_cast<const tjs_uint8 *>(mem.GetInternalBuffer()),
                static_cast<tjs_uint>(mem.GetSize()));
        return TJS_S_OK;
    }
};

// Storages.saveOctet(storage, octet): writes the octet's bytes to a file.
struct PcPlayStoragesOctet {
    static tjs_error saveOctet(tTJSVariant *result, tjs_int numparams,
                               tTJSVariant **param, iTJSDispatch2 *) {
        if(numparams < 2) return TJS_E_BADPARAMCOUNT;
        if(param[1]->Type() != tvtOctet)
            TVPThrowExceptionMessage(TJS_W("saveOctet: data must be an octet"));
        tTJSVariantOctet *oct = param[1]->AsOctetNoAddRef();
        const ttstr name = TVPNormalizeStorageName(ttstr(*param[0]));
        std::unique_ptr<tTJSBinaryStream> stream(
            TVPCreateStream(name, TJS_BS_WRITE));
        if(oct && oct->GetLength())
            stream->WriteBuffer(oct->GetData(), oct->GetLength());
        if(result) *result = (tjs_int)1;
        return TJS_S_OK;
    }
};

NCB_ATTACH_CLASS(PcPlayStoragesOctet, Storages) {
    RawCallback(TJS_W("saveOctet"), &PcPlayStoragesOctet::saveOctet, TJS_STATICMEMBER);
};

NCB_ATTACH_CLASS(PcPlayDataPack, Scripts) {
    RawCallback(TJS_W("loadDataPack"), &PcPlayDataPack::load, TJS_STATICMEMBER);
    RawCallback(TJS_W("saveDataPack"), &PcPlayDataPack::save, TJS_STATICMEMBER);
    RawCallback(TJS_W("makeDataPackDigest"), &PcPlayDataPack::digest, TJS_STATICMEMBER);
    RawCallback(TJS_W("makeDataPackThumb"), &PcPlayDataPack::thumb, TJS_STATICMEMBER);
};
