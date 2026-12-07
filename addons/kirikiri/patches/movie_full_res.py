"""Decode movies at their full size.

krkr2's video decoder (taken from Kodi) asks ffmpeg for half-resolution
decoding ("lowres") when a movie has more pixels per second than 1400x720 at
30 fps. Kodi only did that on platforms that scale the picture back up when
showing it. KiriKiri's layer-mode movies (used for event animations) size
the layer from the stream's real size, so a 1920x1080 movie fills only the
top-left quarter of its layer. This patch removes the half-resolution hint.
Usage: python3 movie_full_res.py <krkr2 checkout>
"""
import pathlib
import sys

path = pathlib.Path(sys.argv[1]) / "cpp/core/movie/ffmpeg/FactoryCodec.cpp"
src = path.read_text(encoding="utf-8")
old = '        options.m_keys.emplace_back("lowres", "1");\n'
if src.count(old) != 1:
    sys.exit("movie_full_res.py: krkr2 changed, cannot find the lowres hint")
src = src.replace(
    old,
    "        (void)pixelrate;  // PCPlay: decode at full size (layer-mode movies).\n")
path.write_text(src, encoding="utf-8")
print("Patched", path)
