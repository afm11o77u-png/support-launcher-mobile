import { DRIVE_WEB_SCOPES } from "../domain/constants";

interface TokenResponse {
  access_token?: string;
  expires_in?: number;
  scope?: string;
  error?: string;
  error_description?: string;
}

interface TokenClient {
  requestAccessToken: (override?: { prompt?: "" | "consent" }) => void;
}

interface GoogleIdentity {
  accounts: {
    oauth2: {
      initTokenClient: (config: {
        client_id: string;
        scope: string;
        callback: (response: TokenResponse) => void;
        error_callback?: (error: { type?: string; message?: string }) => void;
      }) => TokenClient;
      revoke: (token: string, done?: () => void) => void;
    };
  };
}

declare global {
  interface Window {
    google?: GoogleIdentity;
  }
}

const TOKEN_KEY = "slm.v1.token";
const SCRIPT = "https://accounts.google.com/gsi/client";

export interface AccessToken {
  accessToken: string;
  expiresAt: number;
  scope?: string;
}

let loading: Promise<void> | null = null;

function loadScript(): Promise<void> {
  if (window.google?.accounts?.oauth2) return Promise.resolve();
  if (typeof navigator !== "undefined" && navigator.onLine === false) {
    return Promise.reject(new Error("オフラインのため Google にサインインできません。"));
  }
  if (!loading) {
    loading = new Promise((resolve, reject) => {
      const existing = document.querySelector<HTMLScriptElement>(`script[src="${SCRIPT}"]`);
      const script = existing ?? document.createElement("script");
      script.src = SCRIPT;
      script.async = true;
      script.onload = () => resolve();
      script.onerror = () => {
        loading = null;
        script.remove();
        reject(new Error("Google サインインのスクリプトを読み込めませんでした。"));
      };
      if (!existing) document.head.appendChild(script);
    });
  }
  return loading;
}

export function readToken(): AccessToken | null {
  try {
    const raw = sessionStorage.getItem(TOKEN_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as AccessToken;
    if (!parsed.accessToken || parsed.expiresAt < Date.now() + 60_000) {
      sessionStorage.removeItem(TOKEN_KEY);
      return null;
    }
    return parsed;
  } catch {
    return null;
  }
}

export function clearToken(): void {
  const current = readToken();
  sessionStorage.removeItem(TOKEN_KEY);
  if (current && window.google?.accounts?.oauth2) {
    try {
      window.google.accounts.oauth2.revoke(current.accessToken);
    } catch {
      /* サインアウト済みでもローカルのトークンは捨てる */
    }
  }
}

export async function requestAccessToken(clientId: string, consent = false): Promise<AccessToken> {
  const id = clientId.trim();
  if (!id) throw new Error("ウェブ用クライアント ID を入力してください。");
  await loadScript();
  const google = window.google;
  if (!google?.accounts?.oauth2) throw new Error("Google サインインを初期化できませんでした。");
  const token = await new Promise<AccessToken>((resolve, reject) => {
    const client = google.accounts.oauth2.initTokenClient({
      client_id: id,
      scope: DRIVE_WEB_SCOPES,
      callback: (response) => {
        if (!response.access_token) {
          reject(new Error(response.error_description || response.error || "サインインがキャンセルされました。"));
          return;
        }
        const expiresIn = Number(response.expires_in) || 3600;
        resolve({
          accessToken: response.access_token,
          expiresAt: Date.now() + expiresIn * 1000,
          scope: typeof response.scope === "string" ? response.scope : undefined,
        });
      },
      error_callback: (error) => reject(new Error(error.message || error.type || "サインインに失敗しました。")),
    });
    client.requestAccessToken(consent ? { prompt: "consent" } : { prompt: "" });
  });
  sessionStorage.setItem(TOKEN_KEY, JSON.stringify(token));
  return token;
}
