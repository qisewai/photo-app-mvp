import { requestJson } from "./client";
import type {
  AdminLoginRequest,
  AdminLoginResponse,
  GeoPhotoResponse,
  AdminMeResponse,
  HeicToolStatusResponse,
  PhotoListResponse,
  RootItem,
  ScanJobItem,
  ScanSettingResponse,
  ScanSettingUpdateRequest,
  SystemInfoResponse,
  UserCreateRequest,
  UserItem,
} from "../types";

export function adminLogin(payload: AdminLoginRequest) {
  return requestJson<AdminLoginResponse>("/api/v1/admin/login", {
    method: "POST",
    body: JSON.stringify(payload),
  });
}

export function adminMe(token: string) {
  return requestJson<AdminMeResponse>("/api/v1/admin/me", { token });
}

export function fetchHeicTools(token: string) {
  return requestJson<HeicToolStatusResponse>("/api/v1/admin/heic-tools", { token });
}

export function fetchAdminSystemInfo(token: string) {
  return requestJson<SystemInfoResponse>("/api/v1/admin/system-info", { token });
}

export function adminScan(token: string, rootPath?: string) {
  return requestJson<ScanJobItem>("/api/v1/admin/scan", {
    method: "POST",
    token,
    body: JSON.stringify({
      root_path: rootPath?.trim() ? rootPath.trim() : null,
    }),
  });
}

export function fetchAdminScanJobs(token: string, limit = 20) {
  const params = new URLSearchParams({ limit: String(limit) });
  return requestJson<ScanJobItem[]>(`/api/v1/admin/scan-jobs?${params.toString()}`, { token });
}

export function stopAdminScanJob(token: string, jobId: string) {
  return requestJson<ScanJobItem>(`/api/v1/admin/scan-jobs/${encodeURIComponent(jobId)}/stop`, {
    method: "POST",
    token,
  });
}

export function fetchAdminPhotos(
  token: string,
  page: number,
  pageSize: number,
  mediaType?: "image" | "video"
) {
  const params = new URLSearchParams({
    page: String(page),
    page_size: String(pageSize),
  });
  if (mediaType) {
    params.set("media_type", mediaType);
  }
  return requestJson<PhotoListResponse>(`/api/v1/admin/media?${params.toString()}`, {
    token,
  });
}

export function fetchAdminMapPhotos(
  token: string,
  params: {
    minLng: number;
    minLat: number;
    maxLng: number;
    maxLat: number;
    limit?: number;
    zoom?: number;
  }
) {
  const query = new URLSearchParams({
    min_lng: String(params.minLng),
    min_lat: String(params.minLat),
    max_lng: String(params.maxLng),
    max_lat: String(params.maxLat),
  });
  if (params.limit) {
    query.set("limit", String(params.limit));
  }
  if (typeof params.zoom === "number") {
    query.set("zoom", params.zoom.toFixed(2));
  }

  return requestJson<GeoPhotoResponse>(`/api/v1/admin/media-map?${query.toString()}`, {
    token,
  });
}

export function fetchAdminRoots(token: string) {
  return requestJson<RootItem[]>("/api/v1/admin/roots", { token });
}

export function addAdminRoot(token: string, rootPath: string) {
  return requestJson<RootItem>("/api/v1/admin/roots", {
    method: "POST",
    token,
    body: JSON.stringify({ root_path: rootPath }),
  });
}

export function removeAdminRoot(token: string, rootId: number) {
  return requestJson<Record<string, never>>(`/api/v1/admin/roots/${rootId}`, {
    method: "DELETE",
    token,
  });
}

export function fetchAdminScanSettings(token: string) {
  return requestJson<ScanSettingResponse>("/api/v1/admin/scan-settings", { token });
}

export function updateAdminScanSettings(token: string, payload: ScanSettingUpdateRequest) {
  return requestJson<ScanSettingResponse>("/api/v1/admin/scan-settings", {
    method: "PUT",
    token,
    body: JSON.stringify(payload),
  });
}

export function fetchAdminUsers(token: string) {
  return requestJson<UserItem[]>("/api/v1/admin/users", { token });
}

export function createAdminUser(token: string, payload: UserCreateRequest) {
  return requestJson<UserItem>("/api/v1/admin/users", {
    method: "POST",
    token,
    body: JSON.stringify(payload),
  });
}

export function updateAdminUserPassword(token: string, userId: number, password: string) {
  return requestJson<Record<string, never>>(`/api/v1/admin/users/${userId}/password`, {
    method: "PUT",
    token,
    body: JSON.stringify({ password }),
  });
}

export function deleteAdminUser(token: string, userId: number) {
  return requestJson<Record<string, never>>(`/api/v1/admin/users/${userId}`, {
    method: "DELETE",
    token,
  });
}
