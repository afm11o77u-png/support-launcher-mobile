import fs from "node:fs";
import path from "node:path";

const DRIVE_FILES_ENDPOINT = "https://www.googleapis.com/drive/v3/files";
const DRIVE_UPLOAD_ENDPOINT = "https://www.googleapis.com/upload/drive/v3/files";
const OAUTH_TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token";

function requireEnv(name) {
  const value = process.env[name]?.trim();
  if (!value) {
    throw new Error(`Missing required environment variable: ${name}`);
  }
  return value;
}

function escapeDriveQuery(value) {
  return value.replace(/\\/g, "\\\\").replace(/'/g, "\\'");
}

async function fetchAccessToken(clientId, clientSecret, refreshToken) {
  const body = new URLSearchParams({
    client_id: clientId,
    client_secret: clientSecret,
    refresh_token: refreshToken,
    grant_type: "refresh_token",
  });
  const res = await fetch(OAUTH_TOKEN_ENDPOINT, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: body.toString(),
  });
  const text = await res.text();
  if (!res.ok) {
    throw new Error(`Failed to refresh OAuth access token (${res.status}): ${text}`);
  }
  const json = JSON.parse(text);
  if (!json.access_token) {
    throw new Error("OAuth token response did not include access_token");
  }
  return json.access_token;
}

async function driveJsonRequest(url, accessToken, options = {}) {
  const res = await fetch(url, {
    ...options,
    headers: {
      Authorization: `Bearer ${accessToken}`,
      ...(options.headers || {}),
    },
  });
  const text = await res.text();
  if (!res.ok) {
    throw new Error(`Google Drive API error (${res.status}): ${text}`);
  }
  return text ? JSON.parse(text) : {};
}

async function findChildFolderId(accessToken, parentId, folderName) {
  const q = `name = '${escapeDriveQuery(folderName)}' and mimeType = 'application/vnd.google-apps.folder' and trashed = false and '${escapeDriveQuery(parentId)}' in parents`;
  const url = `${DRIVE_FILES_ENDPOINT}?q=${encodeURIComponent(q)}&fields=files(id,name)&pageSize=5`;
  const data = await driveJsonRequest(url, accessToken);
  return data.files?.[0]?.id || null;
}

async function ensureChildFolderId(accessToken, parentId, folderName) {
  const existing = await findChildFolderId(accessToken, parentId, folderName);
  if (existing) return existing;
  const created = await driveJsonRequest(`${DRIVE_FILES_ENDPOINT}?fields=id`, accessToken, {
    method: "POST",
    headers: { "Content-Type": "application/json; charset=UTF-8" },
    body: JSON.stringify({
      name: folderName,
      mimeType: "application/vnd.google-apps.folder",
      parents: [parentId],
    }),
  });
  if (!created.id) {
    throw new Error(`Failed to create Drive folder: ${folderName}`);
  }
  return created.id;
}

async function findChildFileId(accessToken, folderId, fileName) {
  const q = `name = '${escapeDriveQuery(fileName)}' and '${escapeDriveQuery(folderId)}' in parents and trashed = false`;
  const url = `${DRIVE_FILES_ENDPOINT}?q=${encodeURIComponent(q)}&fields=files(id,name)&pageSize=5`;
  const data = await driveJsonRequest(url, accessToken);
  return data.files?.[0]?.id || null;
}

async function uploadResumable(accessToken, folderId, fileName, mimeType, filePath) {
  const stat = fs.statSync(filePath);
  const existingId = await findChildFileId(accessToken, folderId, fileName);

  const initUrl = existingId
    ? `${DRIVE_UPLOAD_ENDPOINT}/${encodeURIComponent(existingId)}?uploadType=resumable&fields=id`
    : `${DRIVE_UPLOAD_ENDPOINT}?uploadType=resumable&fields=id`;

  const metadata = existingId
    ? { name: fileName, mimeType }
    : { name: fileName, mimeType, parents: [folderId] };

  const initRes = await fetch(initUrl, {
    method: existingId ? "PATCH" : "POST",
    headers: {
      Authorization: `Bearer ${accessToken}`,
      "Content-Type": "application/json; charset=UTF-8",
      "X-Upload-Content-Type": mimeType,
      "X-Upload-Content-Length": String(stat.size),
    },
    body: JSON.stringify(metadata),
  });

  if (!initRes.ok) {
    const errText = await initRes.text();
    throw new Error(`Failed to initiate resumable upload for ${fileName} (${initRes.status}): ${errText}`);
  }

  const uploadUrl = initRes.headers.get("location");
  if (!uploadUrl) {
    throw new Error(`Missing upload Location header for ${fileName}`);
  }

  const fileBytes = fs.readFileSync(filePath);
  const putRes = await fetch(uploadUrl, {
    method: "PUT",
    headers: {
      "Content-Type": mimeType,
      "Content-Length": String(stat.size),
    },
    body: fileBytes,
  });

  const putText = await putRes.text();
  if (!putRes.ok) {
    throw new Error(`Failed to upload ${fileName} (${putRes.status}): ${putText}`);
  }

  const result = putText ? JSON.parse(putText) : {};
  console.log(`${existingId ? "Updated" : "Created"} ${fileName} in Google Drive (id=${result.id || existingId}, size=${stat.size})`);
}

async function main() {
  const clientId = requireEnv("GDRIVE_CLIENT_ID");
  const clientSecret = requireEnv("GDRIVE_CLIENT_SECRET");
  const refreshToken = requireEnv("GDRIVE_REFRESH_TOKEN");
  const apkPath = requireEnv("APK_PATH");
  const latestJsonPath = requireEnv("LATEST_JSON_PATH");
  const folderSpec = (process.env.GDRIVE_RELEASE_FOLDER || "SupportLauncherMobile/releases")
    .split("/")
    .map((s) => s.trim())
    .filter(Boolean);

  if (folderSpec.length === 0) {
    throw new Error("GDRIVE_RELEASE_FOLDER must specify at least one folder name");
  }

  const accessToken = await fetchAccessToken(clientId, clientSecret, refreshToken);

  let currentParentId = "root";
  for (const folderName of folderSpec) {
    currentParentId = await ensureChildFolderId(accessToken, currentParentId, folderName);
  }

  await uploadResumable(
    accessToken,
    currentParentId,
    path.basename(apkPath),
    "application/vnd.android.package-archive",
    apkPath,
  );

  await uploadResumable(
    accessToken,
    currentParentId,
    path.basename(latestJsonPath),
    "application/json",
    latestJsonPath,
  );
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
