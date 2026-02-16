import { requestJson } from "./client";
import type {
  AdminLoginRequest,
  AdminLoginResponse,
  AdminMeResponse,
  HeicToolStatusResponse,
  PhotoListResponse,
  ScanResponse,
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

export function adminScan(token: string, rootPath?: string) {
  return requestJson<ScanResponse>("/api/v1/admin/scan", {
    method: "POST",
    token,
    body: JSON.stringify({
      root_path: rootPath?.trim() ? rootPath.trim() : null,
    }),
  });
}

export function fetchAdminPhotos(token: string, page: number, pageSize: number) {
  const params = new URLSearchParams({
    page: String(page),
    page_size: String(pageSize),
  });
  return requestJson<PhotoListResponse>(`/api/v1/admin/photos?${params.toString()}`, {
    token,
  });
}
