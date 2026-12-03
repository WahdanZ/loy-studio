#!/usr/bin/env bash
# LOY Next — the isolated development build of LOY Studio
#
# Same features as the release build (app/release_config.py), plus local intelligence. Runs
# side-by-side with production LOY Studio and never shares its data:
#   - Isolated data directory: ~/Library/Application Support/LOY Studio Next
#   - Isolated TLS identity, SQLite event store, workspaces & Deck Studio state
#   - Isolated port: 18429 (production stays on 18420)
#   - Isolated hub name: "LOY Next (Mac)"
#   - Local intelligence (audio, meeting notes, assistant) on for this process only
#   - Experimental Native macOS Touch Bar mirror is OFF by default (pass --native-touchbar to opt in)
#
# Usage:
#   ./scripts/loy-next.sh                        # Start desktop app + menu bar (Semantic mode)
#   ./scripts/loy-next.sh --native-touchbar      # Opt in to experimental native Touch Bar mirror
#   ./scripts/loy-next.sh --headless             # Start LAN TLS server without desktop window
#   ./scripts/loy-next.sh stop                   # Cleanly stop LOY Next + any Touch Bar helper
#   ./scripts/loy-next.sh status                 # Show running status and isolated data paths
#   ./scripts/loy-next.sh import                 # Copy settings, layouts and art from production LOY Studio
#                                                #   (backs up LOY Next data first; production is never changed)
#   ./scripts/loy-next.sh rebuild-android [ADDR] # Rebuild & install isolated LOY Next Android APK
#   ./scripts/loy-next.sh rebuild-bridge         # Recompile macos/loy_touchbar_bridge

set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

export LOY_DATA_DIR="${LOY_DATA_DIR:-$HOME/Library/Application Support/LOY Studio Next}"
export LOY_HUB_NAME="${LOY_HUB_NAME:-LOY Next (Mac)}"
PORT="${LOY_NEXT_PORT:-18429}"

CMD="start"
HEADLESS=0
NATIVE_TB="${LOY_EXPERIMENTAL_NATIVE_TOUCHBAR:-0}"
ANDROID_TARGET=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    start|stop|status|import|rebuild-android|rebuild-bridge)
      CMD="$1"
      shift
      if [[ "$CMD" == "rebuild-android" && $# -gt 0 && "$1" != --* ]]; then
        ANDROID_TARGET="$1"
        shift
      fi
      ;;
    --headless)
      HEADLESS=1
      shift
      ;;
    --native-touchbar)
      NATIVE_TB=1
      shift
      ;;
    -h|--help)
      sed -n '2,22p' "$0" | sed 's/^# \{0,1\}//'
      exit 0
      ;;
    *)
      echo "Unknown option: $1 (run with --help)" >&2
      exit 2
      ;;
  esac
done

case "$CMD" in
  stop)
    echo "▣ Stopping LOY Next (port $PORT)…"
    pkill -TERM -f "loy_touchbar_bridge" 2>/dev/null || true
    pkill -TERM -f "desktop_app.py --port $PORT" 2>/dev/null || true
    pkill -TERM -f "app/server.py --lan --port $PORT" 2>/dev/null || true
    sleep 0.4
    echo "✓ LOY Next stopped (production LOY Studio untouched)."
    exit 0
    ;;
  status)
    echo "▣ LOY Next Status"
    echo "  Data dir : $LOY_DATA_DIR"
    echo "  Port     : https://127.0.0.1:$PORT"
    if pgrep -f "(desktop_app.py|app/server.py).*--port $PORT" >/dev/null 2>&1; then
      echo "  Server   : RUNNING"
    else
      echo "  Server   : STOPPED"
    fi
    if pgrep -f "loy_touchbar_bridge" >/dev/null 2>&1; then
      echo "  TouchBar : RUNNING (experimental)"
    else
      echo "  TouchBar : STOPPED"
    fi
    exit 0
    ;;
  import)
    PROD_DATA="${LOY_PROD_DATA_DIR:-$HOME/Library/Application Support/LOY Studio}"
    if pgrep -f "(desktop_app.py|app/server.py).*--port $PORT" >/dev/null 2>&1; then
      echo "LOY Next is running; stop it first: $0 stop" >&2
      exit 1
    fi
    echo "▣ Importing from LOY Studio ($PROD_DATA) into LOY Next ($LOY_DATA_DIR)…"
    echo "  Paired displays and developer workspaces must be approved again; secrets are not copied."
    exec "$ROOT/.venv/bin/python" -m app.migration --from "$PROD_DATA" --to "$LOY_DATA_DIR"
    ;;
  rebuild-bridge)
    echo "▣ Rebuilding macos/loy_touchbar_bridge…"
    clang -O2 -fobjc-arc \
      -framework Foundation -framework AppKit -framework ApplicationServices \
      -framework CoreGraphics -framework IOSurface \
      "$ROOT/macos/loy_touchbar_bridge.m" -o "$ROOT/macos/loy_touchbar_bridge"
    echo "✓ Built $ROOT/macos/loy_touchbar_bridge"
    exit 0
    ;;
  rebuild-android)
    JAVA_HOME_OPT=""
    if [[ -d "$HOME/Library/Java/JavaVirtualMachines/openjdk-22.0.2/Contents/Home" ]]; then
      JAVA_HOME_OPT="-Dorg.gradle.java.home=$HOME/Library/Java/JavaVirtualMachines/openjdk-22.0.2/Contents/Home"
    fi
    echo "▣ Building & installing isolated LOY Next Android variant (io.github.wahdanz.loystudio.next)…"
    if [[ -n "$ANDROID_TARGET" ]]; then
      (cd "$ROOT/mobile/android" && ANDROID_SERIAL="$ANDROID_TARGET" ./gradlew :app:installNextgenDebug $JAVA_HOME_OPT --console=plain)
    else
      (cd "$ROOT/mobile/android" && ./gradlew :app:installNextgenDebug $JAVA_HOME_OPT --console=plain)
    fi
    echo "✓ Installed LOY Next (production io.github.wahdanz.loystudio untouched)."
    exit 0
    ;;
esac

export LOY_ENABLE_LOCAL_INTELLIGENCE=1
export LOY_EXPERIMENTAL_NATIVE_TOUCHBAR="$NATIVE_TB"

mkdir -p "$LOY_DATA_DIR"

echo "▣ Starting LOY Next (isolated development build)"
echo "  Data dir        : $LOY_DATA_DIR"
echo "  Hub name        : $LOY_HUB_NAME"
echo "  Port            : https://127.0.0.1:$PORT"
echo "  Native TouchBar : $([[ "$NATIVE_TB" == "1" ]] && echo 'ENABLED (experimental opt-in)' || echo 'OFF (semantic default)')"

if [[ "$HEADLESS" == "1" ]]; then
  exec "$ROOT/.venv/bin/python" "$ROOT/app/server.py" --lan --port "$PORT"
else
  exec "$ROOT/.venv/bin/python" "$ROOT/desktop_app.py" --port "$PORT"
fi
