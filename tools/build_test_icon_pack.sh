#!/usr/bin/env bash
# Builds a tiny ADW-style icon pack used to verify launcher theming on a device
# or emulator. Output: tools/test-icon-pack/build/test-icon-pack.apk
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$ROOT/tools/test-icon-pack"
OUT="$SRC/build"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ] && [ -f "$ROOT/local.properties" ]; then
  SDK="$(sed -n 's/^sdk.dir=//p' "$ROOT/local.properties")"
fi
if [ -z "$SDK" ]; then
  echo "Set ANDROID_HOME or sdk.dir in local.properties" >&2
  exit 1
fi

BUILD_TOOLS="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
AAPT2="$BUILD_TOOLS/aapt2"
ZIPALIGN="$BUILD_TOOLS/zipalign"
APKSIGNER="$BUILD_TOOLS/apksigner"

KEYSTORE="$ROOT/tools/test-icon-pack/debug.keystore"
rm -rf "$OUT"
mkdir -p "$OUT/compiled" "$OUT/apk" "$OUT/res/drawable"

python3 - "$OUT/res/drawable" <<'PY'
import struct, zlib, sys, os
out = sys.argv[1]

def write_png(path, size, pixel):
    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xffffffff)
    raw = b"".join(b"\x00" + b"".join(pixel(x, y) for x in range(size)) for y in range(size))
    ihdr = struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0)
    png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")
    with open(path, "wb") as f:
        f.write(png)

def circle(size, fill, bg=(0, 0, 0, 0)):
    cx = cy = (size - 1) / 2
    r = size * 0.46
    def pix(x, y):
        d = ((x - cx) ** 2 + (y - cy) ** 2) ** 0.5
        return bytes(fill if d <= r else bg)
    return pix

write_png(os.path.join(out, "pack_icon.png"), 96, circle(96, (255, 0, 170, 255)))
write_png(os.path.join(out, "mapped_settings.png"), 192, circle(192, (255, 0, 170, 255)))
write_png(os.path.join(out, "iconback.png"), 192, circle(192, (20, 20, 20, 255)))
write_png(os.path.join(out, "iconupon.png"), 192, lambda x, y: bytes((255, 220, 0, 180) if y < 18 else (0, 0, 0, 0)))
# Opaque outside the circle so DST_OUT punches the icon to a circle.
def mask(x, y):
    cx = cy = 95.5
    d = ((x - cx) ** 2 + (y - cy) ** 2) ** 0.5
    return bytes((255, 255, 255, 255) if d > 90 else (0, 0, 0, 0))
write_png(os.path.join(out, "iconmask.png"), 192, mask)
write_png(os.path.join(out, "calendar_1.png"), 192, circle(192, (0, 200, 255, 255)))
for day in range(1, 32):
    write_png(os.path.join(out, f"calendar_{day}.png"), 192, circle(192, (0, 80 + day * 5, 255, 255)))
PY

"$AAPT2" compile --dir "$OUT/res" -o "$OUT/compiled"
"$AAPT2" link \
  -o "$OUT/apk/unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$SRC/AndroidManifest.xml" \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  -A "$SRC/assets" \
  "$OUT/compiled"/*.flat

"$ZIPALIGN" -f 4 "$OUT/apk/unsigned.apk" "$OUT/apk/aligned.apk"

if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Test Icon Pack,O=LastLauncher,C=US" >/dev/null
fi
"$APKSIGNER" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT/test-icon-pack.apk" "$OUT/apk/aligned.apk"
echo "$OUT/test-icon-pack.apk"
