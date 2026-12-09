"""Run only YU-RIS scripts that use the engine's standard script key.

YU-RIS scrambles compiled scripts with a 4-byte key. The engine's own default
key is CRC32("Yu-ris"); some developers set their own key to protect their
scripts. yuris-kernel can work such keys out from the script files or the
game's .exe. PCPlay does not do that (see README.md, "What PCPlay will not
do"): this patch accepts only the standard key, or no key at all, after the
same structure check the engine uses. Any other game stops with
PCPLAY_CUSTOM_SCRIPT_KEY, which the add-on turns into a plain message.
Usage: python3 standard_script_key.py <yuris-kernel checkout>
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from common import edit  # noqa: E402

S = "standard_script_key.py"
root = pathlib.Path(sys.argv[1])
keys = root / "crates/yu-engine/src/keys.rs"

new_fn = '''    /// PCPlay: the standard YU-RIS key, or no key, and nothing else.
    /// (addons/yuris/patches/standard_script_key.py)
    pub fn resolve_script_key(
        &self,
        _explicit: Option<[u8; 4]>,
    ) -> Result<ScriptKey, Failure> {
        let (samples, command_count, table) = self.load_key_samples()?;
        if samples.is_empty() {
            return Ok(ScriptKey {
                bytes: DEFAULT_KEY_BYTES,
                source: KeySource::Default,
            });
        }
        let all_v2 = samples
            .iter()
            .all(|sample| yu_format::ystb::is_v2(sample.version));
        for bytes in [DEFAULT_KEY_BYTES, [0u8; 4]] {
            let fits = if all_v2 {
                table.as_ref().is_some_and(|table| {
                    samples.iter().all(|sample| {
                        yu_format::ystb::Segments::decrypt_with_table(
                            &sample.data,
                            &bytes,
                            table,
                            b"key-probe",
                        )
                        .is_ok()
                    })
                })
            } else {
                validate_key(bytes, &samples, command_count)
            };
            if fits {
                return Ok(ScriptKey {
                    bytes,
                    source: KeySource::Default,
                });
            }
        }
        Err(Failure::runtime(
            "PCPLAY_CUSTOM_SCRIPT_KEY: this game's scripts are locked with the developer's own key; \\
             PCPlay only runs games that use the standard YU-RIS key",
        ))
    }

    /// Upstream key search, kept for reference; PCPlay does not call it.
    #[allow(dead_code)]
    fn resolve_script_key_upstream(
'''

edit(keys, [
    ("    pub fn resolve_script_key(\n", new_fn, "resolve_script_key"),
], S)
print("standard_script_key.py: applied")
