"""Read big .ypf archives from PCPlay's folder instead of a second copy.

Adds crates/yu-vfs/src/pcplay_link.rs (from addons/yuris/rust-src) and makes
the engine open archives, loose files and the archive check through it. See
that file for how the add-on hands the open files to the engine. Reads inside
an archive use pread, so two readers of one archive never disturb each other.
Usage: python3 linked_files.py <yuris-kernel checkout>
"""
import pathlib
import shutil
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from common import edit  # noqa: E402

S = "linked_files.py"
root = pathlib.Path(sys.argv[1])
here = pathlib.Path(__file__).resolve().parent
vfs = root / "crates/yu-vfs/src"

shutil.copyfile(here.parent / "rust-src/pcplay_link.rs", vfs / "pcplay_link.rs")

edit(vfs / "lib.rs", [
    ("pub mod ypf;\n", "pub mod ypf;\npub mod pcplay_link;\n", "module list"),
], S)

seek_old = (
    "        file.seek(SeekFrom::Start(self.base_offset + entry.data_offset))\n"
    "            .map_err(|e| io_error(&self.path, e))?;\n"
)
seek_new = "        let pcplay_pos = self.base_offset + entry.data_offset;\n"
ypf = vfs / "ypf.rs"
text = ypf.read_text(encoding="utf-8")
if text.count(seek_old) != 2:
    sys.exit(f"{S}: yuris-kernel changed, expected 2 entry reads in ypf.rs")
text = text.replace(seek_old, seek_new)
read_old = "        file.read_exact(&mut raw).map_err(|e| {\n"
read_new = "        crate::pcplay_link::read_exact_at(&mut file, &mut raw, pcplay_pos).map_err(|e| {\n"
if text.count(read_old) != 2:
    sys.exit(f"{S}: yuris-kernel changed, expected 2 payload reads in ypf.rs")
text = text.replace(read_old, read_new)
ypf.write_text(text, encoding="utf-8")

edit(ypf, [
    ("        let mut file = File::open(&path).map_err(|e| io_error(&path, e))?;\n",
     "        let mut file = crate::pcplay_link::open(&path).map_err(|e| io_error(&path, e))?;\n",
     "archive open"),
], S)

edit(vfs / "dir.rs", [
    ("        fs::read(real).map_err(|e| {\n",
     "        crate::pcplay_link::read(real).map_err(|e| {\n",
     "loose file read"),
], S)

edit(root / "crates/yu-engine/src/project.rs", [
    ("fn has_ypf_magic(path: &Path) -> bool {\n    let Ok(mut file) = File::open(path) else {\n",
     "fn has_ypf_magic(path: &Path) -> bool {\n    let Ok(mut file) = yu_vfs::pcplay_link::open(path) else {\n",
     "archive check"),
    ("use std::fs::File;\n", "", "File import (no longer used)"),
], S)
print("linked_files.py: applied")
