const FILES = "https://www.googleapis.com/drive/v3/files";

export function escapeDriveQuery(value: string): string {
  return (value ?? "").replace(/\\/g, "\\\\").replace(/'/g, "\\'");
}

export function rootFolderQuery(name: string): string {
  return `name = '${escapeDriveQuery(name)}' and mimeType = 'application/vnd.google-apps.folder' and trashed = false and 'root' in parents`;
}

export function childFolderQuery(parentId: string, name: string): string {
  return `name = '${escapeDriveQuery(name)}' and mimeType = 'application/vnd.google-apps.folder' and trashed = false and '${escapeDriveQuery(parentId)}' in parents`;
}

export function childFileQuery(folderId: string, fileName: string): string {
  return `name = '${escapeDriveQuery(fileName)}' and '${escapeDriveQuery(folderId)}' in parents and trashed = false`;
}

export function listUrl(query: string): string {
  return `${FILES}?q=${encodeURIComponent(query)}&fields=files(id,name)&pageSize=5`;
}

export function downloadUrl(fileId: string): string {
  return `${FILES}/${encodeURIComponent(fileId)}?alt=media`;
}

export function uploadUrl(existingFileId: string | null): string {
  if (!existingFileId) return "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id";
  return `https://www.googleapis.com/upload/drive/v3/files/${encodeURIComponent(existingFileId)}?uploadType=multipart&fields=id`;
}
