#!/usr/bin/env bash
# deck-remote-input 0단계 검증 스크립트
#
# Steam Deck 게이밍 모드에서 "클립보드 + Ctrl+V" 방식으로
# WoW 채팅창에 한글이 들어가는지 확인합니다. 메시지는 절대 전송(Enter)하지 않습니다.
#
# 사용법 (deck 계정으로, SSH 등 터미널에서):
#   bash probe.sh            # 클립보드 점검 → XTEST → ydotool 순서로 모두 시험
#   bash probe.sh xtest      # XTEST 방식만
#   bash probe.sh ydotool    # ydotool 방식만 (sudo 필요)
#   bash probe.sh clip       # 클립보드 점검만 (게임 입력 없음)
# 옵션:
#   --no-open    Enter로 채팅창을 열지 않음 (채팅창을 직접 열어 둔 경우)
#   --delay N    준비 후 입력까지 대기 초 (기본 3)
# 환경 변수:
#   PROBE_DISPLAY=:0   X 디스플레이를 직접 지정 (기본: :1 있으면 :1)
#
# 클립보드/키 입력 방식은 Decktation(MIT, https://github.com/silverfoxy/decktation)을 참고했습니다.

set -u

MODE="all"
OPEN_CHAT=1
DELAY=3
while [ $# -gt 0 ]; do
  case "$1" in
    all|clip|xtest|ydotool) MODE="$1" ;;
    --no-open) OPEN_CHAT=0 ;;
    --delay) shift; DELAY="${1:-3}" ;;
    -h|--help) sed -n '2,20p' "$0"; exit 0 ;;
    *) echo "알 수 없는 인자: $1 (bash probe.sh --help)"; exit 2 ;;
  esac
  shift
done

PLUGIN_BIN="${DECKTATION_BIN:-$HOME/homebrew/plugins/decktation/bin}"
[ -d "$PLUGIN_BIN" ] || PLUGIN_BIN="/home/deck/homebrew/plugins/decktation/bin"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/dri-probe.XXXXXX")"
OWN_SOCK="/tmp/dri-probe-ydotool.sock"
DECKTATION_SOCK="/tmp/decktation-ydotool.sock"
YDOTOOLD_STARTED=0
CLIP_BACKUP=""
CLIP_TOUCHED=0
declare -a SUMMARY=()

say()  { printf '%s\n' "$*"; }
ok()   { printf '  [OK]   %s\n' "$*"; }
bad()  { printf '  [실패] %s\n' "$*"; }
info() { printf '  -      %s\n' "$*"; }
hr()   { printf -- '----------------------------------------------------------\n'; }
note() { SUMMARY+=("$*"); }

cleanup() {
  if [ "$CLIP_TOUCHED" = 1 ] && [ -n "${XCLIP:-}" ]; then
    if [ -n "$CLIP_BACKUP" ] && [ -f "$CLIP_BACKUP" ]; then
      "$XCLIP" -selection clipboard -in < "$CLIP_BACKUP" >/dev/null 2>&1 && info "이전 클립보드 텍스트를 복구했습니다."
    fi
  fi
  if [ "$YDOTOOLD_STARTED" = 1 ]; then
    sudo pkill -f -- "--socket-path $OWN_SOCK" >/dev/null 2>&1
    sudo rm -f "$OWN_SOCK" >/dev/null 2>&1
  fi
  rm -rf "$WORK"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# ---------------------------------------------------------------------------
# 1. 환경 점검
# ---------------------------------------------------------------------------
hr; say "1) 환경 점검"; hr

if [ "$(id -u)" = 0 ]; then
  bad "root로 실행 중입니다. deck 계정으로 실행해 주세요 (sudo 없이: bash probe.sh)."
  exit 1
fi
export XDG_RUNTIME_DIR="/run/user/$(id -u)"
info "사용자: $(id -un) (uid $(id -u))"
[ -r /etc/os-release ] && info "OS: $(. /etc/os-release; echo "${PRETTY_NAME:-?} ${VERSION_ID:-}")"

if [ -n "${PROBE_DISPLAY:-}" ]; then
  export DISPLAY="$PROBE_DISPLAY"
elif [ -S "$XDG_RUNTIME_DIR/gamescope-0" ] && [ -e /tmp/.X11-unix/X1 ]; then
  export DISPLAY=":1"
elif [ -e /tmp/.X11-unix/X0 ]; then
  export DISPLAY=":0"
fi
info "X 소켓: $(ls /tmp/.X11-unix 2>/dev/null | tr '\n' ' ')"
if [ -S "$XDG_RUNTIME_DIR/gamescope-0" ]; then ok "게이밍 모드(gamescope) 실행 중"; else bad "gamescope 소켓 없음 — 게이밍 모드에서 실행 중인지 확인하세요."; fi
if [ -n "${DISPLAY:-}" ]; then info "사용할 DISPLAY=$DISPLAY"; else bad "사용할 X 디스플레이를 찾지 못했습니다."; exit 1; fi

WOW_PROC="$(pgrep -af -i 'wow[a-z]*(-64)?\.exe' 2>/dev/null | grep -vi 'battle\|agent\|crash' | head -1)"
if [ -n "$WOW_PROC" ]; then ok "WoW 프로세스: $(printf '%s' "$WOW_PROC" | grep -oi '[^/\\ ]*wow[^/\\ ]*\.exe' | head -1)"
else info "WoW 프로세스를 찾지 못했습니다 (clip 점검만 할 때는 괜찮습니다)."; fi

find_tool() {
  local name="$1"
  if [ -x "$PLUGIN_BIN/$name" ]; then printf '%s' "$PLUGIN_BIN/$name"; return; fi
  command -v "$name" 2>/dev/null
}
XCLIP="$(find_tool xclip)"
YDOTOOL="$(find_tool ydotool)"
YDOTOOLD="$(find_tool ydotoold)"
PY="$(command -v python3 2>/dev/null)"
[ -x /usr/bin/python3 ] && PY=/usr/bin/python3

if [ -n "$XCLIP" ]; then ok "xclip: $XCLIP"; else bad "xclip 없음 (Decktation 플러그인 설치 경로: $PLUGIN_BIN)"; fi
if [ -n "$YDOTOOL" ] && [ -n "$YDOTOOLD" ]; then ok "ydotool: $YDOTOOL"; else info "ydotool/ydotoold 없음 → ydotool 시험은 건너뜁니다."; fi
if [ -n "$PY" ]; then ok "python3: $PY"; else info "python3 없음 → XTEST 시험은 건너뜁니다."; fi

# X 접속 확인 (필요하면 XAUTHORITY 후보를 시도)
x_ok() { "$XCLIP" -selection clipboard -out -target TARGETS >/dev/null 2>"$WORK/xerr" || ! grep -qi "can't open display\|cannot open display" "$WORK/xerr"; }
if [ -n "$XCLIP" ] && ! x_ok; then
  for cand in "$XDG_RUNTIME_DIR"/xauth_* "$XDG_RUNTIME_DIR"/.mutter-Xwaylandauth* "$HOME/.Xauthority"; do
    [ -f "$cand" ] || continue
    export XAUTHORITY="$cand"
    if x_ok; then info "XAUTHORITY=$cand 사용"; break; fi
    unset XAUTHORITY
  done
  if ! x_ok; then bad "DISPLAY=$DISPLAY 에 접속하지 못했습니다: $(head -1 "$WORK/xerr")"; note "X 접속 실패 ($DISPLAY)"; fi
fi

# ---------------------------------------------------------------------------
# 2. 클립보드 점검
# ---------------------------------------------------------------------------
CLIP_OK=0
set_clipboard() {   # $1 = 텍스트
  printf '%s' "$1" > "$WORK/payload"
  "$XCLIP" -selection clipboard -in < "$WORK/payload" >/dev/null 2>"$WORK/clip.err" || return 1
  CLIP_TOUCHED=1
  "$XCLIP" -selection clipboard -out > "$WORK/readback" 2>>"$WORK/clip.err" || return 1
  cmp -s "$WORK/payload" "$WORK/readback"
}

hr; say "2) 클립보드에 한글 넣기"; hr
if [ -z "$XCLIP" ]; then
  bad "xclip이 없어 진행할 수 없습니다."; note "클립보드: xclip 없음"
else
  # 이전 텍스트 백업 (텍스트가 있을 때만)
  if "$XCLIP" -selection clipboard -out -target TARGETS 2>/dev/null | grep -qE '^(UTF8_STRING|STRING|TEXT|text/plain)'; then
    "$XCLIP" -selection clipboard -out > "$WORK/backup" 2>/dev/null && CLIP_BACKUP="$WORK/backup"
  fi
  if set_clipboard "클립보드 테스트 안녕하세요 123"; then
    ok "UTF-8 한글을 클립보드에 넣고 그대로 다시 읽었습니다."; CLIP_OK=1; note "클립보드: 정상"
  else
    bad "클립보드 쓰기/읽기 실패: $(head -1 "$WORK/clip.err" 2>/dev/null)"; note "클립보드: 실패"
  fi
fi
[ "$MODE" = clip ] && { hr; say "클립보드 점검만 완료했습니다."; exit 0; }
[ "$CLIP_OK" = 1 ] || { say "클립보드가 동작하지 않아 게임 입력 시험을 중단합니다."; exit 1; }

# ---------------------------------------------------------------------------
# 키 입력 도구
# ---------------------------------------------------------------------------
cat > "$WORK/xtest.py" <<'PYEOF'
import ctypes as c, sys
x11 = c.CDLL("libX11.so.6"); xtst = c.CDLL("libXtst.so.6")
x11.XOpenDisplay.argtypes = [c.c_char_p]; x11.XOpenDisplay.restype = c.c_void_p
x11.XCloseDisplay.argtypes = [c.c_void_p]
x11.XDefaultRootWindow.argtypes = [c.c_void_p]; x11.XDefaultRootWindow.restype = c.c_ulong
x11.XGetInputFocus.argtypes = [c.c_void_p, c.POINTER(c.c_ulong), c.POINTER(c.c_int)]
x11.XKeysymToKeycode.argtypes = [c.c_void_p, c.c_ulong]; x11.XKeysymToKeycode.restype = c.c_ubyte
x11.XFetchName.argtypes = [c.c_void_p, c.c_ulong, c.POINTER(c.c_char_p)]
x11.XSync.argtypes = [c.c_void_p, c.c_int]
xtst.XTestQueryExtension.argtypes = [c.c_void_p] + [c.POINTER(c.c_int)] * 4
xtst.XTestFakeKeyEvent.argtypes = [c.c_void_p, c.c_uint, c.c_int, c.c_ulong]
d = x11.XOpenDisplay(None)
if not d: print("XOpenDisplay 실패"); sys.exit(1)
a = [c.c_int() for _ in range(4)]
if not xtst.XTestQueryExtension(d, *[c.byref(v) for v in a]): print("XTEST 확장 없음"); sys.exit(1)
focus, rev = c.c_ulong(), c.c_int()
x11.XGetInputFocus(d, c.byref(focus), c.byref(rev))
action = sys.argv[1]
if action == "focus":
    name = c.c_char_p()
    label = ""
    if focus.value not in (0, 1) and x11.XFetchName(d, focus.value, c.byref(name)) and name.value:
        label = name.value.decode("utf-8", "replace")
    root = focus.value == x11.XDefaultRootWindow(d)
    print(f"0x{focus.value:x} {'(root)' if root else ''} {label}".strip()); sys.exit(0)
kc = lambda sym: x11.XKeysymToKeycode(d, sym)
seqs = {
    "enter": [(kc(0xff0d), 1), (kc(0xff0d), 0)],
    "esc":   [(kc(0xff1b), 1), (kc(0xff1b), 0)],
    "paste": [(kc(0xffe3), 1), (kc(ord("v")), 1), (kc(ord("v")), 0), (kc(0xffe3), 0)],
}
res = [xtst.XTestFakeKeyEvent(d, code, down, 30 if not down else 0) for code, down in seqs[action]]
x11.XSync(d, 0); x11.XCloseDisplay(d)
sys.exit(0 if all(res) else 1)
PYEOF

xtest_key() { "$PY" -I "$WORK/xtest.py" "$1" 2>>"$WORK/xtest.err"; }

YSOCK=""
ydotool_ready() {
  [ -n "$YSOCK" ] && return 0
  say "  ydotool은 가상 키보드를 쓰기 때문에 sudo(deck 비밀번호)가 필요합니다."
  sudo -v || { bad "sudo 인증 실패"; return 1; }
  if sudo test -S "$DECKTATION_SOCK"; then
    YSOCK="$DECKTATION_SOCK"; info "실행 중인 Decktation의 ydotoold를 사용합니다."
    return 0
  fi
  sudo "$YDOTOOLD" --socket-path "$OWN_SOCK" --socket-perm 0600 >"$WORK/ydotoold.log" 2>&1 &
  YDOTOOLD_STARTED=1
  for _ in $(seq 1 30); do
    sudo test -S "$OWN_SOCK" && { YSOCK="$OWN_SOCK"; sleep 1; info "임시 ydotoold를 시작했습니다."; return 0; }
    sleep 0.1
  done
  bad "ydotoold 시작 실패: $(head -2 "$WORK/ydotoold.log" 2>/dev/null)"
  return 1
}
ydotool_key() {
  local codes
  case "$1" in
    enter) codes="28:1 28:0" ;;
    esc)   codes="1:1 1:0" ;;
    paste) codes="29:1 47:1 47:0 29:0" ;;
  esac
  # shellcheck disable=SC2086
  sudo env YDOTOOL_SOCKET="$YSOCK" "$YDOTOOL" key $codes >/dev/null 2>>"$WORK/ydotool.err"
}

# ---------------------------------------------------------------------------
# 3. 게임 입력 시험
# ---------------------------------------------------------------------------
ask_result() {
  local ans
  say ""
  say "  덱 화면의 WoW 채팅창을 확인하고 번호를 입력하세요:"
  say "    1) 한글까지 정상으로 보임"
  say "    2) 글자가 들어갔지만 한글이 깨짐/네모"
  say "    3) 채팅창만 열리고 글자는 없음"
  say "    4) 아무 변화 없음"
  say "  (숫자 키 하나만 누르면 됩니다. Enter 불필요)"
  read -r -n 1 -p "  > " ans < /dev/tty; echo
  RESULT="$ans"
}

run_method() {   # $1 = xtest|ydotool
  local m="$1" label key text
  if [ "$m" = xtest ]; then
    label="A-XTEST"; key=xtest_key
    [ -n "$PY" ] || { note "A XTEST: 건너뜀 (python3 없음)"; return; }
    if ! "$PY" -I -c 'import ctypes; ctypes.CDLL("libXtst.so.6")' 2>/dev/null; then
      bad "libXtst를 불러올 수 없습니다."; note "A XTEST: libXtst 없음"; return
    fi
  else
    label="B-ydotool"; key=ydotool_key
    [ -n "$YDOTOOL" ] && [ -n "$YDOTOOLD" ] || { note "B ydotool: 건너뜀 (도구 없음)"; return; }
    ydotool_ready || { note "B ydotool: 준비 실패"; return; }
  fi

  text="[$label] 안녕하세요 한글 테스트 123 /?!"
  hr; say "3-$label) $label 방식으로 입력"; hr
  say "  덱에서 WoW 화면을 띄우고, 채팅 입력창이 '닫힌' 상태로 두세요."
  [ "$OPEN_CHAT" = 0 ] && say "  (--no-open: 채팅 입력창을 직접 열어 두세요)"
  read -r -p "  준비되면 여기서 Enter를 누르세요 " _ < /dev/tty
  for i in $(seq "$DELAY" -1 1); do printf '  %s...\r' "$i"; sleep 1; done; printf '            \r\n'

  if [ -n "$PY" ]; then info "입력 직전 포커스 창: $("$PY" -I "$WORK/xtest.py" focus 2>/dev/null || echo '확인 불가')"; fi
  set_clipboard "$text" || { bad "클립보드 설정 실패"; note "$label: 클립보드 실패"; return; }

  if [ "$OPEN_CHAT" = 1 ]; then
    if $key enter; then info "Enter(채팅창 열기) 전송"; else bad "Enter 전송 실패"; fi
    sleep 0.3
  fi
  if $key paste; then info "Ctrl+V 전송"; else bad "Ctrl+V 전송 실패"; fi
  sleep 0.5

  ask_result
  case "$RESULT" in
    1) note "$label: 한글 정상 입력" ;;
    2) note "$label: 입력됐지만 한글 깨짐" ;;
    3) note "$label: 채팅창만 열림 (붙여넣기 안 됨)" ;;
    4) note "$label: 변화 없음" ;;
    *) note "$label: 응답 '$RESULT'" ;;
  esac
  if [ "$RESULT" = 1 ] || [ "$RESULT" = 2 ] || [ "$RESULT" = 3 ]; then
    read -r -n 1 -p "  채팅창을 Esc로 비우고 닫을까요? [Y/n] " yn < /dev/tty; echo
    if [ "${yn:-Y}" != n ] && [ "${yn:-Y}" != N ]; then
      $key esc && info "Esc 전송 (닫히지 않았다면 덱에서 직접 지우고 닫아 주세요)"
    fi
  else
    say "  덱 화면에 남은 글자나 열린 창이 있다면 직접 정리해 주세요."
  fi
}

case "$MODE" in
  all)     run_method xtest; run_method ydotool ;;
  xtest)   run_method xtest ;;
  ydotool) run_method ydotool ;;
esac

# ---------------------------------------------------------------------------
# 결과 요약
# ---------------------------------------------------------------------------
hr; say "결과 요약 (아래 내용을 복사해서 알려 주세요)"; hr
say "DISPLAY=$DISPLAY  OS=$( [ -r /etc/os-release ] && . /etc/os-release && echo "${VERSION_ID:-?}")  open_chat=$OPEN_CHAT"
for line in "${SUMMARY[@]}"; do say "- $line"; done
for f in xtest.err ydotool.err; do
  [ -s "$WORK/$f" ] && say "($f) $(tail -2 "$WORK/$f" | tr '\n' ' ')"
done
exit 0
