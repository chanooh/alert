#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
DIST_DIR="$ROOT_DIR/dist"
OUTPUT_NAME="${ALERT_OUTPUT_APP_NAME:-Alert.app}"
if [[ "$OUTPUT_NAME" == */* || "$OUTPUT_NAME" != *.app || "$OUTPUT_NAME" == ".app" ]]; then
  echo "Invalid app bundle name" >&2
  exit 1
fi
mkdir -p "$DIST_DIR"
STAGE_DIR="$(mktemp -d "$DIST_DIR/.alert-build.XXXXXX")"
APP_DIR="$STAGE_DIR/Alert.app"
CONTENTS_DIR="$APP_DIR/Contents"
MACOS_DIR="$CONTENTS_DIR/MacOS"
RESOURCES_DIR="$CONTENTS_DIR/Resources"

echo "[1/4] Building Release binary..."
cd "$ROOT_DIR"
swift build -c release

BIN_PATH="$ROOT_DIR/.build/release/AlertMacApp"
if [[ ! -x "$BIN_PATH" ]]; then
  echo "Release binary not found at $BIN_PATH" >&2
  exit 1
fi

echo "[2/4] Assembling Alert.app bundle..."
mkdir -p "$MACOS_DIR" "$RESOURCES_DIR"
cp "$BIN_PATH" "$MACOS_DIR/Alert"
chmod +x "$MACOS_DIR/Alert"

TRADE_DIR="$ROOT_DIR/TradeRuntime"
VAULT_SOURCE="${HOME}/projects/tttbot/WalletVault"
NODE_BIN="${ALERT_NODE_BIN:-$(command -v node || true)}"
if [[ -z "$NODE_BIN" || ! -x "$NODE_BIN" || ! -f "$TRADE_DIR/package-lock.json" ]]; then
  echo "Node or TradeRuntime lockfile is missing" >&2
  exit 1
fi
if [[ ! -f "$VAULT_SOURCE/loader.mjs" || ! -f "$VAULT_SOURCE/store.mjs" ]]; then
  echo "WalletVault loader is missing" >&2
  exit 1
fi
"$NODE_BIN" -e 'if (Number(process.versions.node.split(".")[0]) < 20) process.exit(1)'
(
  cd "$TRADE_DIR"
  PATH="$(dirname "$NODE_BIN"):$PATH" npm ci --omit=dev --ignore-scripts --no-audit --no-fund
)
mkdir -p "$RESOURCES_DIR/TradeRuntime/WalletVault"
cp "$NODE_BIN" "$RESOURCES_DIR/TradeRuntime/node"
chmod +x "$RESOURCES_DIR/TradeRuntime/node"
cp "$TRADE_DIR"/*.mjs "$TRADE_DIR/package.json" "$TRADE_DIR/signature-catalog.generated.json" "$RESOURCES_DIR/TradeRuntime/"
cp "$VAULT_SOURCE/loader.mjs" "$VAULT_SOURCE/store.mjs" "$RESOURCES_DIR/TradeRuntime/WalletVault/"
cp -R "$TRADE_DIR/node_modules" "$RESOURCES_DIR/TradeRuntime/node_modules"

cat > "$CONTENTS_DIR/Info.plist" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleDevelopmentRegion</key>
  <string>zh_CN</string>
  <key>CFBundleExecutable</key>
  <string>Alert</string>
  <key>CFBundleIdentifier</key>
  <string>dev.chanooh.alert.mac</string>
  <key>CFBundleInfoDictionaryVersion</key>
  <string>6.0</string>
  <key>CFBundleName</key>
  <string>Alert</string>
  <key>CFBundleDisplayName</key>
  <string>Alert</string>
  <key>CFBundlePackageType</key>
  <string>APPL</string>
  <key>CFBundleShortVersionString</key>
  <string>0.10.1</string>
  <key>CFBundleVersion</key>
  <string>1</string>
  <key>LSMinimumSystemVersion</key>
  <string>14.0</string>
  <key>CFBundleIconFile</key>
  <string>AppIcon</string>
  <key>NSHighResolutionCapable</key>
  <true/>
</dict>
</plist>
PLIST

echo "[3/4] Generating AppIcon.icns..."
ICONSET_DIR="$(mktemp -d)/AppIcon.iconset"
mkdir -p "$ICONSET_DIR"
swift - "$ICONSET_DIR" <<'SWIFT'
import AppKit

let outDir = CommandLine.arguments[1]
let sizes: [(String, Int)] = [
    ("icon_16x16.png", 16),
    ("icon_16x16@2x.png", 32),
    ("icon_32x32.png", 32),
    ("icon_32x32@2x.png", 64),
    ("icon_128x128.png", 128),
    ("icon_128x128@2x.png", 256),
    ("icon_256x256.png", 256),
    ("icon_256x256@2x.png", 512),
    ("icon_512x512.png", 512),
    ("icon_512x512@2x.png", 1024)
]

func renderIcon(px: Int) -> Data {
    let size = CGSize(width: px, height: px)
    let rep = NSBitmapImageRep(
        bitmapDataPlanes: nil,
        pixelsWide: px,
        pixelsHigh: px,
        bitsPerSample: 8,
        samplesPerPixel: 4,
        hasAlpha: true,
        isPlanar: false,
        colorSpaceName: .deviceRGB,
        bytesPerRow: 0,
        bitsPerPixel: 0
    )!
    NSGraphicsContext.saveGraphicsState()
    NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: rep)
    let rect = CGRect(origin: .zero, size: size)
    let inset = CGFloat(px) * 0.08
    let bgRect = rect.insetBy(dx: inset, dy: inset)
    let radius = bgRect.width * 0.22
    let path = NSBezierPath(roundedRect: bgRect, xRadius: radius, yRadius: radius)

    let gradient = NSGradient(
        starting: NSColor(calibratedRed: 0.11, green: 0.16, blue: 0.28, alpha: 1.0),
        ending: NSColor(calibratedRed: 0.05, green: 0.08, blue: 0.15, alpha: 1.0)
    )!
    gradient.draw(in: path, angle: -90)

    NSColor(calibratedRed: 0.38, green: 0.65, blue: 0.98, alpha: 0.35).setStroke()
    path.lineWidth = max(1, CGFloat(px) * 0.015)
    path.stroke()

    let symbolConfig = NSImage.SymbolConfiguration(pointSize: CGFloat(px) * 0.44, weight: .bold)
    if let bell = NSImage(systemSymbolName: "bell.badge.fill", accessibilityDescription: nil)?
        .withSymbolConfiguration(symbolConfig) {
        let tinted = NSImage(size: bell.size, flipped: false) { drawRect in
            bell.draw(in: drawRect)
            NSColor(calibratedRed: 0.98, green: 0.56, blue: 0.18, alpha: 1.0).setFill()
            drawRect.fill(using: .sourceAtop)
            return true
        }
        let x = (size.width - tinted.size.width) / 2
        let y = (size.height - tinted.size.height) / 2
        tinted.draw(at: NSPoint(x: x, y: y), from: .zero, operation: .sourceOver, fraction: 1.0)
    }

    NSGraphicsContext.restoreGraphicsState()
    return rep.representation(using: .png, properties: [:])!
}

for (name, px) in sizes {
    let url = URL(fileURLWithPath: outDir).appendingPathComponent(name)
    try! renderIcon(px: px).write(to: url)
}
SWIFT

if command -v iconutil >/dev/null 2>&1; then
  iconutil -c icns "$ICONSET_DIR" -o "$RESOURCES_DIR/AppIcon.icns"
fi
rm -rf "$(dirname "$ICONSET_DIR")"

echo "[4/4] Ad-hoc signing Alert.app..."
codesign --force --deep --sign - "$APP_DIR"
codesign --verify --deep --strict "$APP_DIR"

if [[ -e "$DIST_DIR/$OUTPUT_NAME" ]]; then
  BACKUP="$DIST_DIR/${OUTPUT_NAME%.app}-previous-$(date +%Y%m%d-%H%M%S)-$$.app"
  mv "$DIST_DIR/$OUTPUT_NAME" "$BACKUP"
  echo "Previous app preserved: $BACKUP"
fi
mv "$APP_DIR" "$DIST_DIR/$OUTPUT_NAME"
rmdir "$STAGE_DIR"

echo "Built: $DIST_DIR/$OUTPUT_NAME"
SWIFT_VER="$(swift --version | head -n 1)"
echo "Toolchain: $SWIFT_VER"
