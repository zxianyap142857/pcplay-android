"""Read big game files from PCPlay's folder instead of a second copy.

The add-on puts an empty placeholder (same size, no disk space used) in its
game folder for each big .xp3 / media file, and opens the real file from
PCPlay in the game process (see overlay PcPlayLinks.java). That process sets
PCPLAY_LINKED_FILES to a small map file with one line per linked file:
"<placeholder st_dev> <placeholder st_ino> <open fd> <size>".

With this patch, when the engine opens a placeholder for reading, it reads
the mapped file instead, with its own position (pread), so several streams on
one archive never disturb each other. Writing to a linked file drops the
link, so a game that rewrites a file reads back what it wrote. A placeholder
without a mapping fails like a missing file instead of reading zeros.
Usage: python3 linked_files.py <krkr2 checkout>
"""
import pathlib
import sys

root = pathlib.Path(sys.argv[1])
header = root / "cpp/core/base/impl/StorageImpl.h"
source = root / "cpp/core/base/impl/StorageImpl.cpp"


def replace_once(src, old, new, what):
    if src.count(old) != 1:
        sys.exit(f"linked_files.py: krkr2 changed, cannot find {what}")
    return src.replace(old, new)


# ---------------------------------------------------------------- header
h = header.read_text(encoding="utf-8")
h = replace_once(
    h,
    "class tTVPLocalFileStream : public tTJSBinaryStream {\n"
    "    int Handle;\n"
    "    tTVPMemoryStream *MemBuffer = nullptr;\n"
    "    ttstr FileName;\n",
    "class tTVPLocalFileStream : public tTJSBinaryStream {\n"
    "    int Handle;\n"
    "    tTVPMemoryStream *MemBuffer = nullptr;\n"
    "    ttstr FileName;\n"
    "    // PCPlay: shared read-only descriptor of a linked game file (not owned).\n"
    "    int PcPlayFd = -1;\n"
    "    tjs_uint64 PcPlayPos = 0;\n"
    "    tjs_uint64 PcPlaySize = 0;\n",
    "tTVPLocalFileStream members",
)
header.write_text(h, encoding="utf-8")

# ---------------------------------------------------------------- source
s = source.read_text(encoding="utf-8")

helpers = r'''
#ifndef _WIN32
//---------------------------------------------------------------------------
// PCPlay: linked game files (see addons/kirikiri/patches/linked_files.py)
//---------------------------------------------------------------------------
#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <map>
#include <mutex>
#include <utility>

namespace {
    struct PcPlayLink {
        int fd;
        tjs_uint64 size;
    };
    using PcPlayKey = std::pair<unsigned long long, unsigned long long>;
    constexpr tjs_uint64 kPcPlayLinkMin = 1024 * 1024; // GameMirror.LINK_MIN_BYTES

    std::mutex &pcplayLinkMutex() {
        static std::mutex m;
        return m;
    }

    // Call with the mutex held. Loaded once, on first use.
    std::map<PcPlayKey, PcPlayLink> &pcplayLinks() {
        static std::map<PcPlayKey, PcPlayLink> *links = nullptr;
        if(!links) {
            links = new std::map<PcPlayKey, PcPlayLink>();
            const char *file = std::getenv("PCPLAY_LINKED_FILES");
            if(file && *file) {
                if(FILE *fp = std::fopen(file, "r")) {
                    unsigned long long dev = 0, ino = 0, size = 0;
                    int fd = -1;
                    while(std::fscanf(fp, "%llu %llu %d %llu", &dev, &ino, &fd,
                                      &size) == 4) {
                        if(fd >= 0)
                            (*links)[{ dev, ino }] = { fd, size };
                    }
                    std::fclose(fp);
                }
            }
        }
        return *links;
    }

    // -1: an ordinary file. -2: a placeholder with no linked file.
    // Otherwise the linked descriptor, and its size in `size`.
    int pcplayLinkedFd(int handle, tjs_uint64 &size) {
        struct stat st{};
        if(fstat(handle, &st) != 0 || !S_ISREG(st.st_mode))
            return -1;
        std::lock_guard<std::mutex> lock(pcplayLinkMutex());
        auto &links = pcplayLinks();
        auto it = links.find({ static_cast<unsigned long long>(st.st_dev),
                               static_cast<unsigned long long>(st.st_ino) });
        if(it != links.end() &&
           it->second.size == static_cast<tjs_uint64>(st.st_size)) {
            size = it->second.size;
            return it->second.fd;
        }
        if(static_cast<tjs_uint64>(st.st_size) >= kPcPlayLinkMin &&
           st.st_blocks == 0)
            return -2;
        return -1;
    }

    // The game writes this file itself: from now on read what it wrote.
    void pcplayUnlinkPath(const char *path) {
        struct stat st{};
        if(stat(path, &st) != 0)
            return;
        std::lock_guard<std::mutex> lock(pcplayLinkMutex());
        pcplayLinks().erase({ static_cast<unsigned long long>(st.st_dev),
                              static_cast<unsigned long long>(st.st_ino) });
    }
} // namespace
#endif

'''

anchor = "tTVPLocalFileStream::tTVPLocalFileStream(const ttstr &origname,\n"
s = replace_once(s, anchor, helpers + anchor, "tTVPLocalFileStream constructor")

s = replace_once(
    s,
    "    if(access == TJS_BS_WRITE) {\n"
    "        if(TVPCheckExistentLocalFile(localname)) {\n",
    "    if(access == TJS_BS_WRITE) {\n"
    "#ifndef _WIN32\n"
    "        {\n"
    "            tTJSNarrowStringHolder pcplayPath(localname.c_str());\n"
    "            pcplayUnlinkPath(pcplayPath);\n"
    "        }\n"
    "#endif\n"
    "        if(TVPCheckExistentLocalFile(localname)) {\n",
    "write branch",
)

s = replace_once(
    s,
    "    tTJSNarrowStringHolder holder(localname.c_str());\n"
    "    Handle = open(holder, rw, 0666);\n"
    "    if(Handle < 0) {\n",
    "    tTJSNarrowStringHolder holder(localname.c_str());\n"
    "    if(access != TJS_BS_READ)\n"
    "        pcplayUnlinkPath(holder);\n"
    "    Handle = open(holder, rw, 0666);\n"
    "    if(Handle >= 0 && access == TJS_BS_READ) {\n"
    "        tjs_uint64 linkedSize = 0;\n"
    "        int linked = pcplayLinkedFd(Handle, linkedSize);\n"
    "        if(linked != -1) {\n"
    "            close(Handle);\n"
    "            Handle = -1;\n"
    "            if(linked == -2) // placeholder, but the real file is not available\n"
    "                TVPThrowExceptionMessage(TVPCannotOpenStorage, origname);\n"
    "            PcPlayFd = linked;\n"
    "            PcPlaySize = linkedSize;\n"
    "        }\n"
    "    }\n"
    "    if(Handle < 0 && PcPlayFd < 0) {\n",
    "POSIX open",
)

s = replace_once(
    s,
    "tjs_uint64 tTVPLocalFileStream::Seek(tjs_int64 offset, tjs_int whence) {\n",
    "tjs_uint64 tTVPLocalFileStream::Seek(tjs_int64 offset, tjs_int whence) {\n"
    "    if(PcPlayFd >= 0) {\n"
    "        tjs_int64 base = 0;\n"
    "        if(whence == SEEK_CUR)\n"
    "            base = static_cast<tjs_int64>(PcPlayPos);\n"
    "        else if(whence == SEEK_END)\n"
    "            base = static_cast<tjs_int64>(PcPlaySize);\n"
    "        tjs_int64 next = base + offset;\n"
    "        if(next >= 0)\n"
    "            PcPlayPos = static_cast<tjs_uint64>(next);\n"
    "        return PcPlayPos;\n"
    "    }\n",
    "Seek",
)

s = replace_once(
    s,
    "tjs_uint tTVPLocalFileStream::Read(void *buffer, tjs_uint read_size) {\n",
    "tjs_uint tTVPLocalFileStream::Read(void *buffer, tjs_uint read_size) {\n"
    "#ifndef _WIN32\n"
    "    if(PcPlayFd >= 0) {\n"
    "        tjs_uint done = 0;\n"
    "        while(done < read_size) {\n"
    "            ssize_t n = pread64(PcPlayFd, static_cast<char *>(buffer) + done,\n"
    "                                read_size - done,\n"
    "                                static_cast<off64_t>(PcPlayPos));\n"
    "            if(n < 0 && errno == EINTR)\n"
    "                continue;\n"
    "            if(n <= 0)\n"
    "                break;\n"
    "            done += static_cast<tjs_uint>(n);\n"
    "            PcPlayPos += static_cast<tjs_uint64>(n);\n"
    "        }\n"
    "        return done;\n"
    "    }\n"
    "#endif\n",
    "Read",
)

s = replace_once(
    s,
    "tjs_uint tTVPLocalFileStream::Write(const void *buffer, tjs_uint write_size) {\n",
    "tjs_uint tTVPLocalFileStream::Write(const void *buffer, tjs_uint write_size) {\n"
    "    if(PcPlayFd >= 0)\n"
    "        return 0; // linked files are read-only\n",
    "Write",
)

s = replace_once(
    s,
    "void tTVPLocalFileStream::SetEndOfStorage() {\n",
    "void tTVPLocalFileStream::SetEndOfStorage() {\n"
    "    if(PcPlayFd >= 0)\n"
    "        return;\n",
    "SetEndOfStorage",
)

s = replace_once(
    s,
    "tjs_uint64 tTVPLocalFileStream::GetSize() {\n",
    "tjs_uint64 tTVPLocalFileStream::GetSize() {\n"
    "    if(PcPlayFd >= 0)\n"
    "        return PcPlaySize;\n",
    "GetSize",
)

source.write_text(s, encoding="utf-8")
print("Patched", header, "and", source)
