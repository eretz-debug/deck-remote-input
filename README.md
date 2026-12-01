# deck-remote-input

안드로이드 폰에서 입력한 텍스트(한글 포함)를 Steam Deck 게이밍 모드의 게임(WoW 등) 채팅으로 보내는 프로젝트입니다.
폰 앱이 같은 Wi-Fi의 스팀덱으로 텍스트를 보내면, Decky 플러그인이 클립보드 + Ctrl+V로 게임에 붙여넣습니다.

- `plugin/` — Decky Loader 플러그인 (텍스트 수신 → 붙여넣기)
- `android/` — 안드로이드 앱 "Deck 입력" (채널 선택, 프리셋, 최근 기록)
- `tools/probe.sh` — 0단계 검증 스크립트

클립보드 붙여넣기 방식은 [Decktation](https://github.com/silverfoxy/decktation) (MIT)을 참고했습니다.

## 설치

빌드 파일은 [Releases의 `latest`](https://github.com/eretz-debug/deck-remote-input/releases/tag/latest)에 자동으로 올라갑니다.

**스팀덱 플러그인**
1. Decky 설정 → 개발자 모드 켜기 → **URL에서 플러그인 설치(Install Plugin from URL)**
2. 주소 입력: `https://github.com/eretz-debug/deck-remote-input/releases/download/latest/DeckRemoteInput.zip`
3. 빠른 메뉴(…) → **Deck Remote Input** → '사용' 켜기

**폰 앱**
1. 폰 브라우저로 Releases에서 `DeckRemoteInput.apk` 다운로드 → 설치 ("출처를 알 수 없는 앱" 허용)
2. 앱 실행 → 연결 설정 → **QR 코드로 연결** → 스팀덱 빠른 메뉴의 **폰 연결 QR 보기** 스캔

## 사용법

- 채널(기본/일반/파티/길드/공격대/인스턴스/외치기/귓속말)을 고르고 입력 후 보내기
- **바로 전송** 끄면 채팅창에 넣기만 하고 Enter는 누르지 않음
- **프리셋**: 누르면 바로 전송, 길게 눌러 수정 · '편집'에서 삭제/순서 변경, '+ 추가'로 새 문구
  - `/`로 시작하는 문구(예: `/readycheck`)는 채널 없이 그대로 전송
- **최근 보낸 내용**: 누르면 입력창에 넣기, 길게 누르면 프리셋에 추가
- 스팀덱 빠른 메뉴: 입력 방식 XTEST(권장)/ydotool(예비), 채팅창 자동 열기, 자동 전송, 대기 시간, **3초 뒤 테스트 입력**

## 터미널에서 직접 보내기 (테스트용)

```bash
curl -H "Authorization: Bearer <연결 코드>" -H "Content-Type: application/json" \
  -d '{"text":"/p 안녕하세요","send":false}' http://<스팀덱 IP>:8765/api/send
```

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
