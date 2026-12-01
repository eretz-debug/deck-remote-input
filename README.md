# deck-remote-input

안드로이드 폰에서 입력한 텍스트(한글 포함)를 Steam Deck 게이밍 모드의 게임(WoW 등) 채팅으로 보내는 프로젝트입니다.

- `plugin/` — Decky Loader 플러그인 (텍스트 수신 → 클립보드 붙여넣기)
- `android/` — 안드로이드 앱 (텍스트 입력 → 전송)

클립보드 붙여넣기 방식은 [Decktation](https://github.com/silverfoxy/decktation) (MIT)을 참고합니다.

## 0단계: 한글 붙여넣기 검증 (`tools/probe.sh`)

Steam Deck 게이밍 모드의 WoW 채팅창에 "클립보드 + Ctrl+V" 방식으로 한글이 들어가는지 확인합니다.
메시지는 **전송하지 않고** 채팅창에 넣기만 합니다. Decktation 플러그인이 설치되어 있어야 합니다 (`xclip`, `ydotool`을 재사용).

1. 데스크톱 모드 Konsole에서 한 번만: `passwd` (deck 비밀번호 설정) → `sudo systemctl enable --now sshd` → `ip -4 addr show wlan0`으로 IP 확인
2. 폰 Termux: `pkg install openssh` → `ssh deck@<덱 IP>`
3. 덱을 게이밍 모드로 돌리고 WoW에 접속 (채팅 입력창은 닫힌 상태)
4. SSH에서 실행:

   ```bash
   curl -fsSL https://raw.githubusercontent.com/eretz-debug/deck-remote-input/main/tools/probe.sh -o ~/probe.sh
   bash ~/probe.sh
   ```

   - A) XTEST 방식(sudo 불필요) → B) ydotool 방식(sudo 필요) 순서로 시험합니다.
   - 각 단계 후 덱 화면을 보고 결과 번호(1~4)를 입력합니다.
   - 마지막 "결과 요약"을 복사해서 공유해 주세요.

옵션: `bash ~/probe.sh xtest` / `ydotool` / `clip`, `--no-open`(채팅창을 직접 연 경우), `--delay 5`.
