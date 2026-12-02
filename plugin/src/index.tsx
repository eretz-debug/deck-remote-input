import {
  ButtonItem,
  ConfirmModal,
  DropdownItem,
  Field,
  ModalRoot,
  PanelSection,
  PanelSectionRow,
  SliderField,
  ToggleField,
  showModal,
  staticClasses,
} from "@decky/ui";
import { callable, definePlugin, toaster } from "@decky/api";
import { useEffect, useState } from "react";
import { FaMobileAlt } from "react-icons/fa";
import qrcode from "qrcode-generator";

type Settings = {
  enabled: boolean;
  port: number;
  token: string;
  method: "xtest" | "ydotool";
  open_chat: boolean;
  auto_send: boolean;
  open_delay_ms: number;
  send_delay_ms: number;
  close_after_send: boolean;
  close_delay_ms: number;
  restore_clipboard: boolean;
};

type State = {
  version: string;
  settings: Settings;
  ips: string[];
  running: boolean;
  server_error: string | null;
  last: { time: number; ok: boolean; chars?: number; error?: string; client: string } | null;
  tools: { xclip: boolean; python: boolean; ydotool: boolean; ydotoold: boolean };
  pair_uri: string;
};

type Result = { ok: boolean; error?: string; token?: string };

type UpdateInfo = {
  ok: boolean;
  error?: string;
  current: string;
  version?: string;
  sha256?: string;
  zip?: string;
  commit?: string;
  update_available?: boolean;
};

const PLUGIN_NAME = "Deck Remote Input";

const getState = callable<[], State>("get_state");
const setSetting = callable<[key: string, value: unknown], Result>("set_setting");
const regenerateToken = callable<[], Result>("regenerate_token");
const resetSettings = callable<[], Result>("reset_settings");
const testInject = callable<[delaySeconds: number], Result>("test_inject");
const checkUpdate = callable<[force: boolean], UpdateInfo>("check_update");

type DeckyLoaderBackend = { call?: (route: string, ...args: unknown[]) => Promise<unknown> };

/** Ask Decky's own installer to update this plugin (it shows a confirmation prompt and checks the hash). */
async function installUpdate(info: UpdateInfo): Promise<string | null> {
  const backend = (window as unknown as { DeckyBackend?: DeckyLoaderBackend }).DeckyBackend;
  if (typeof backend?.call !== "function") return "이 Decky 버전에서는 자동 설치를 쓸 수 없어요. URL로 다시 설치해 주세요.";
  if (!info.zip || !info.version || !info.sha256) return "업데이트 정보가 부족해요.";
  try {
    // install_plugin(artifact, name, version, hash, install_type); 2 = update
    await backend.call("utilities/install_plugin", info.zip, PLUGIN_NAME, info.version, info.sha256, 2);
  } catch (e) {
    return `설치 요청 실패: ${String(e)}`;
  }
  // The open panel belongs to the old version; leave it so the new one loads cleanly.
  try {
    const state = (window as unknown as {
      DeckyPluginLoader?: { deckyState?: { publicState?: () => { activePlugin?: { name?: string } | null }; closeActivePlugin?: () => void } };
    }).DeckyPluginLoader?.deckyState;
    if (state?.publicState?.().activePlugin?.name === PLUGIN_NAME) state.closeActivePlugin?.();
  } catch {
    /* optional */
  }
  return null;
}

function qrDataUrl(text: string): string {
  const qr = qrcode(0, "M");
  qr.addData(text);
  qr.make();
  return qr.createDataURL(6, 2);
}

function PairModal({ state, closeModal }: { state: State; closeModal?: () => void }) {
  const host = state.ips[0] ?? "IP 없음";
  return (
    <ModalRoot onCancel={closeModal} onOK={closeModal}>
      <div style={{ display: "flex", gap: "24px", alignItems: "center" }}>
        <img
          src={qrDataUrl(state.pair_uri)}
          style={{ width: "240px", height: "240px", imageRendering: "pixelated", background: "white", borderRadius: "8px" }}
        />
        <div style={{ fontSize: "16px", lineHeight: 1.7 }}>
          <div style={{ fontSize: "20px", fontWeight: "bold", marginBottom: "8px" }}>폰 앱에서 QR 스캔</div>
          <div>주소: <b>{host}</b></div>
          <div>포트: <b>{state.settings.port}</b></div>
          <div>연결 코드: <b style={{ letterSpacing: "2px" }}>{state.settings.token}</b></div>
          <div style={{ opacity: 0.7, marginTop: "8px" }}>폰과 스팀덱이 같은 Wi-Fi에 있어야 합니다.</div>
        </div>
      </div>
    </ModalRoot>
  );
}

function lastText(last: State["last"]): string {
  if (!last) return "아직 받은 메시지 없음";
  const time = new Date(last.time * 1000).toLocaleTimeString();
  return last.ok ? `${time} · ${last.chars}자 입력됨` : `${time} · 실패 (${last.error})`;
}

function Content() {
  const [state, setState] = useState<State | null>(null);
  const [busy, setBusy] = useState(false);
  const [updateInfo, setUpdateInfo] = useState<UpdateInfo | null>(null);
  const [checking, setChecking] = useState(false);

  const runCheck = async (force: boolean) => {
    setChecking(true);
    try {
      setUpdateInfo(await checkUpdate(force));
    } catch (e) {
      setUpdateInfo({ ok: false, error: String(e), current: state?.version ?? "?" });
    }
    setChecking(false);
  };

  const refresh = async () => {
    try {
      setState(await getState());
    } catch (e) {
      console.error("deck-remote-input: get_state failed", e);
    }
  };

  useEffect(() => {
    void refresh();
    void runCheck(false);
    const timer = setInterval(refresh, 2000);
    return () => clearInterval(timer);
  }, []);

  const update = async (key: keyof Settings, value: unknown) => {
    const result = await setSetting(key, value);
    if (!result.ok) toaster.toast({ title: "Deck Remote Input", body: result.error ?? "설정 실패" });
    await refresh();
  };

  if (!state) {
    return (
      <PanelSection>
        <PanelSectionRow>
          <Field focusable highlightOnFocus label="불러오는 중…" />
        </PanelSectionRow>
      </PanelSection>
    );
  }

  const s = state.settings;
  const address = state.ips.length ? `${state.ips[0]}:${s.port}` : `(IP 없음):${s.port}`;
  const missing = [!state.tools.xclip && "xclip", !state.tools.python && "python3"].filter(Boolean);

  return (
    <>
      <PanelSection title="연결">
        <PanelSectionRow>
          <ToggleField label="사용" checked={s.enabled} onChange={(v) => update("enabled", v)} />
        </PanelSectionRow>
        <PanelSectionRow>
          <Field focusable highlightOnFocus label="상태" description={state.server_error ?? undefined}>
            {state.running ? "대기 중" : "꺼짐"}
          </Field>
        </PanelSectionRow>
        <PanelSectionRow>
          <Field focusable highlightOnFocus label="주소">{address}</Field>
        </PanelSectionRow>
        <PanelSectionRow>
          <Field focusable highlightOnFocus label="연결 코드">
            <span style={{ letterSpacing: "2px" }}>{s.token}</span>
          </Field>
        </PanelSectionRow>
        <PanelSectionRow>
          <ButtonItem layout="below" onClick={() => showModal(<PairModal state={state} />)}>
            폰 연결 QR 보기
          </ButtonItem>
        </PanelSectionRow>
        <PanelSectionRow>
          <Field focusable highlightOnFocus label="마지막 수신">{lastText(state.last)}</Field>
        </PanelSectionRow>
        {missing.length > 0 && (
          <PanelSectionRow>
            <Field focusable highlightOnFocus label="경고" description="Decktation 플러그인을 설치하거나 이 플러그인을 다시 설치하세요.">
              {missing.join(", ")} 없음
            </Field>
          </PanelSectionRow>
        )}
      </PanelSection>

      <PanelSection title="입력 방식">
        <PanelSectionRow>
          <DropdownItem
            label="키 입력"
            rgOptions={[
              { data: "xtest", label: "XTEST (권장)" },
              { data: "ydotool", label: "ydotool (예비)" },
            ]}
            selectedOption={s.method}
            onChange={(o) => update("method", o.data)}
          />
        </PanelSectionRow>
        <PanelSectionRow>
          <ToggleField
            label="채팅창 자동 열기"
            description="붙여넣기 전에 Enter를 누릅니다"
            checked={s.open_chat}
            onChange={(v) => update("open_chat", v)}
          />
        </PanelSectionRow>
        <PanelSectionRow>
          <ToggleField
            label="자동 전송"
            description="붙여넣은 뒤 Enter를 누릅니다 (앱 설정이 우선)"
            checked={s.auto_send}
            onChange={(v) => update("auto_send", v)}
          />
        </PanelSectionRow>
        <PanelSectionRow>
          <ToggleField
            label="전송 후 채팅창 닫기"
            description="바로 전송 뒤 Esc를 눌러 입력창 포커스를 없앱니다"
            checked={s.close_after_send}
            onChange={(v) => update("close_after_send", v)}
          />
        </PanelSectionRow>
        <PanelSectionRow>
          <SliderField
            label="채팅창 열기 후 대기"
            value={s.open_delay_ms}
            min={0}
            max={1000}
            step={50}
            showValue
            valueSuffix="ms"
            onChange={(v) => update("open_delay_ms", v)}
          />
        </PanelSectionRow>
        <PanelSectionRow>
          <SliderField
            label="전송 전 대기"
            value={s.send_delay_ms}
            min={0}
            max={1000}
            step={50}
            showValue
            valueSuffix="ms"
            onChange={(v) => update("send_delay_ms", v)}
          />
        </PanelSectionRow>
        {s.close_after_send && (
          <PanelSectionRow>
            <SliderField
              label="전송 후 닫기 전 대기"
              value={s.close_delay_ms}
              min={0}
              max={1000}
              step={50}
              showValue
              valueSuffix="ms"
              onChange={(v) => update("close_delay_ms", v)}
            />
          </PanelSectionRow>
        )}
      </PanelSection>

      <PanelSection title="도구">
        <PanelSectionRow>
          <ButtonItem
            layout="below"
            disabled={busy}
            description="누른 뒤 메뉴를 닫고 게임 화면으로 돌아가세요. 3초 뒤 채팅창에 테스트 문구를 넣습니다(전송 안 함)."
            onClick={async () => {
              setBusy(true);
              const result = await testInject(3);
              setBusy(false);
              toaster.toast({
                title: "Deck Remote Input",
                body: result.ok ? "테스트 입력을 보냈습니다" : `실패: ${result.error}`,
              });
            }}
          >
            {busy ? "입력 대기 중…" : "3초 뒤 테스트 입력"}
          </ButtonItem>
        </PanelSectionRow>
        <PanelSectionRow>
          <ButtonItem
            layout="below"
            description="기존에 연결된 폰은 다시 연결해야 합니다."
            onClick={async () => {
              await regenerateToken();
              await refresh();
            }}
          >
            연결 코드 새로 만들기
          </ButtonItem>
        </PanelSectionRow>
        <PanelSectionRow>
          <ButtonItem
            layout="below"
            description="입력 방식·대기 시간 등 모든 설정을 처음 값으로 돌립니다. 연결 코드는 유지됩니다."
            onClick={() =>
              showModal(
                <ConfirmModal
                  strTitle="설정 초기화"
                  strDescription="모든 설정을 기본값으로 되돌릴까요? 연결 코드는 그대로 유지되어 폰을 다시 연결할 필요가 없습니다."
                  strOKButtonText="초기화"
                  strCancelButtonText="취소"
                  onOK={async () => {
                    const result = await resetSettings();
                    toaster.toast({ title: PLUGIN_NAME, body: result.ok ? "설정을 기본값으로 되돌렸어요" : `실패: ${result.error}` });
                    await refresh();
                  }}
                />,
              )
            }
          >
            설정 초기화
          </ButtonItem>
        </PanelSectionRow>
      </PanelSection>

      <PanelSection title="업데이트">
        <PanelSectionRow>
          <Field focusable highlightOnFocus label="설치된 버전">{state.version}</Field>
        </PanelSectionRow>
        <PanelSectionRow>
          <Field
            focusable
            highlightOnFocus
            label="최신 버전"
            description={updateInfo && !updateInfo.ok ? updateInfo.error : undefined}
          >
            {checking ? "확인 중…" : updateInfo?.ok ? updateInfo.version : "-"}
          </Field>
        </PanelSectionRow>
        {updateInfo?.ok && updateInfo.update_available ? (
          <PanelSectionRow>
            <ButtonItem
              layout="below"
              description="Decky 설치 확인 창이 뜨면 설치를 누르세요. 설정과 연결 코드는 유지됩니다."
              onClick={async () => {
                const error = await installUpdate(updateInfo);
                toaster.toast({ title: PLUGIN_NAME, body: error ?? `v${updateInfo.version} 설치를 요청했어요` });
              }}
            >
              v{updateInfo.version}(으)로 업데이트
            </ButtonItem>
          </PanelSectionRow>
        ) : null}
        <PanelSectionRow>
          <ButtonItem layout="below" disabled={checking} onClick={() => runCheck(true)}>
            {updateInfo?.ok && !updateInfo.update_available ? "최신 버전이에요 · 다시 확인" : "업데이트 확인"}
          </ButtonItem>
        </PanelSectionRow>
      </PanelSection>
    </>
  );
}

export default definePlugin(() => ({
  name: PLUGIN_NAME,
  titleView: <div className={staticClasses.Title}>Deck Remote Input</div>,
  content: <Content />,
  icon: <FaMobileAlt />,
}));
