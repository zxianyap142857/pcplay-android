"""Movie quality for PCPlay: fast (half-size decoding, enlarged) or full.

krkr2's video decoder (from Kodi) decodes big movies (more than 1400x720 at
30 fps) at half size, which keeps 1080p movies smooth on phones. Overlay-mode
movies are scaled up by the GPU, but layer-mode movies (used for event
animations) fill a layer of the movie's real size, so the half-size picture
covered only its top-left quarter. Decoding at full size fixes the size but
drops a 1080p60 movie to about 5 fps on a phone.

This patch keeps the fast half-size decoding and doubles each frame while
converting it to RGBA, with a cheap 2x bilinear filter (one average per new
pixel), so the movie fills its layer at nearly the old speed.

PCPlay's "Full quality" setting (environment variable PCPLAY_MOVIE_QUALITY
set to "full" by the add-on) turns half-size decoding off instead: sharper,
but much slower on phones.
Usage: python3 movie_quality.py <krkr2 checkout>
"""
import pathlib
import sys

path = pathlib.Path(sys.argv[1]) / "cpp/core/movie/ffmpeg/KRMovieLayer.cpp"
src = path.read_text(encoding="utf-8")

edits = [
    ("NS_KRMOVIE_BEGIN\n",
     """NS_KRMOVIE_BEGIN

// PCPlay: average of two RGBA pixels, per channel (rounds down).
static inline uint32_t PcPlayAvg(uint32_t a, uint32_t b) {
    return (a & b) + (((a ^ b) >> 1) & 0x7f7f7f7fu);
}

// PCPlay: double a w x h RGBA picture into (2w) x (2h), bilinear.
static void PcPlayUpscale2x(const uint32_t *in, int w, int h, uint32_t *out) {
    const int ow = w * 2;
    for(int y = 0; y < h; ++y) {
        const uint32_t *row = in + (size_t)y * w;
        uint32_t *even = out + (size_t)(y * 2) * ow;
        for(int x = 0; x < w; ++x) {
            const uint32_t p = row[x];
            even[x * 2] = p;
            even[x * 2 + 1] = x + 1 < w ? PcPlayAvg(p, row[x + 1]) : p;
        }
    }
    for(int y = 0; y < h; ++y) {
        const uint32_t *a = out + (size_t)(y * 2) * ow;
        const uint32_t *b = y + 1 < h ? a + (size_t)ow * 2 : a;
        uint32_t *odd = out + (size_t)(y * 2 + 1) * ow;
        for(int x = 0; x < ow; ++x)
            odd[x] = PcPlayAvg(a[x], b[x]);
    }
}
"""),
    ("""    int processed = sws_scale(img_convert_ctx, pic.data, pic.iLineSize, 0,
                              pic.iHeight, &data, &datasize);
""",
     """    int processed = sws_scale(img_convert_ctx, pic.data, pic.iLineSize, 0,
                              pic.iHeight, &data, &datasize);

    // PCPlay: the decoder may give half-size frames for big movies; the
    // layer has the movie's real size, so double the frame to fill it.
    {
        long fullW = 0, fullH = 0;
        m_pPlayer->GetVideoSize(&fullW, &fullH);
        if(fullW >= width * 2 - 1 && fullW <= width * 2 &&
           fullH >= height * 2 - 1 && fullH <= height * 2) {
            uint8_t *big = (uint8_t *)TJSAlignedAlloc(
                (size_t)width * height * 16, 4);
            PcPlayUpscale2x(reinterpret_cast<const uint32_t *>(data), width,
                            height, reinterpret_cast<uint32_t *>(big));
            TJSAlignedDealloc(data);
            data = big;
            width *= 2;
            height *= 2;
        }
    }
"""),
]
for old, new in edits:
    if src.count(old) != 1:
        sys.exit("movie_quality.py: krkr2 changed, cannot find: "
                 + old.strip()[:60])
    src = src.replace(old, new)
path.write_text(src, encoding="utf-8")
print("Patched", path)

# Full quality: skip the half-size decoding hint.
factory = pathlib.Path(sys.argv[1]) / "cpp/core/movie/ffmpeg/FactoryCodec.cpp"
fsrc = factory.read_text(encoding="utf-8")
old = '        options.m_keys.emplace_back("lowres", "1");\n'
if fsrc.count(old) != 1:
    sys.exit("movie_quality.py: krkr2 changed, cannot find the lowres hint")
fsrc = fsrc.replace(old, """        // PCPlay: "Full quality" decodes big movies at full size.
        const char *pcplayQuality = std::getenv("PCPLAY_MOVIE_QUALITY");
        if(!(pcplayQuality && std::strcmp(pcplayQuality, "full") == 0))
            options.m_keys.emplace_back("lowres", "1");
""")
if fsrc.count("#include <cstdlib>") == 0:
    fsrc = "#include <cstdlib>\n#include <cstring>\n" + fsrc
factory.write_text(fsrc, encoding="utf-8")
print("Patched", factory)
