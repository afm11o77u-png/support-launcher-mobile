import crypto from "node:crypto";
import http from "node:http";
import readline from "node:readline/promises";
import { stdin as input, stdout as output } from "node:process";

const SCOPE = "https://www.googleapis.com/auth/drive.file";

function base64Url(buf) {
  return buf.toString("base64").replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

async function main() {
  const rl = readline.createInterface({ input, output });
  try {
    const clientId = (process.env.GDRIVE_CLIENT_ID || await rl.question("OAuth Client ID: ")).trim();
    const clientSecret = (process.env.GDRIVE_CLIENT_SECRET || await rl.question("OAuth Client Secret: ")).trim();
    if (!clientId || !clientSecret) {
      throw new Error("Client ID and Client Secret are required.");
    }

    const codeVerifier = base64Url(crypto.randomBytes(48));
    const codeChallenge = base64Url(crypto.createHash("sha256").update(codeVerifier).digest());
    const expectedState = base64Url(crypto.randomBytes(24));

    let resolveCode;
    let rejectCode;
    const codePromise = new Promise((resolve, reject) => {
      resolveCode = resolve;
      rejectCode = reject;
    });

    const server = http.createServer((req, res) => {
      const reqUrl = new URL(req.url || "/", "http://127.0.0.1");
      if (reqUrl.pathname !== "/") {
        res.writeHead(404);
        res.end("Not Found");
        return;
      }
      const err = reqUrl.searchParams.get("error");
      if (err) {
        res.writeHead(400, { "Content-Type": "text/html; charset=utf-8" });
        res.end(`<h1>認証エラー</h1><p>${err}</p>`);
        rejectCode(new Error(`OAuth error: ${err}`));
        return;
      }
      const code = reqUrl.searchParams.get("code");
      const state = reqUrl.searchParams.get("state");
      if (!code || state !== expectedState) {
        res.writeHead(400, { "Content-Type": "text/html; charset=utf-8" });
        res.end("<h1>無効なコールバック</h1>");
        return;
      }
      res.writeHead(200, { "Content-Type": "text/html; charset=utf-8" });
      res.end("<h1>認証完了</h1><p>ターミナルに戻ってください。このタブは閉じて構いません。</p>");
      resolveCode(code);
    });

    await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
    const { port } = server.address();
    const redirectUri = `http://127.0.0.1:${port}`;

    const authUrl = new URL("https://accounts.google.com/o/oauth2/v2/auth");
    authUrl.searchParams.set("client_id", clientId);
    authUrl.searchParams.set("redirect_uri", redirectUri);
    authUrl.searchParams.set("response_type", "code");
    authUrl.searchParams.set("scope", SCOPE);
    authUrl.searchParams.set("code_challenge", codeChallenge);
    authUrl.searchParams.set("code_challenge_method", "S256");
    authUrl.searchParams.set("state", expectedState);
    authUrl.searchParams.set("access_type", "offline");
    authUrl.searchParams.set("prompt", "consent");

    console.log("\n以下の URL をブラウザで開いて Google アカウントでログイン・許可してください:\n");
    console.log(authUrl.toString());
    console.log("\nコールバックを待機中...");

    const code = await codePromise;
    server.close();

    const tokenRes = await fetch("https://oauth2.googleapis.com/token", {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({
        client_id: clientId,
        client_secret: clientSecret,
        code,
        code_verifier: codeVerifier,
        redirect_uri: redirectUri,
        grant_type: "authorization_code",
      }).toString(),
    });
    const tokenText = await tokenRes.text();
    if (!tokenRes.ok) {
      throw new Error(`Token exchange failed (${tokenRes.status}): ${tokenText}`);
    }
    const tokenJson = JSON.parse(tokenText);
    if (!tokenJson.refresh_token) {
      throw new Error("refresh_token が返されませんでした。Google アカウントのアプリ連携を一度解除してから再実行してください。");
    }

    console.log("\n=== GitHub Secrets に登録する値 ===");
    console.log(`GDRIVE_CLIENT_ID=${clientId}`);
    console.log(`GDRIVE_CLIENT_SECRET=${clientSecret}`);
    console.log(`GDRIVE_REFRESH_TOKEN=${tokenJson.refresh_token}`);
  } finally {
    rl.close();
  }
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
