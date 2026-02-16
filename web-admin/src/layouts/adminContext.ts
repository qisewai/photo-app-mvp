import { useOutletContext } from "react-router-dom";

import type { AdminMeResponse } from "../types";

export interface AdminOutletContext {
  token: string; // 当前登录 token
  me: AdminMeResponse; // 当前登录用户信息
  handleApiError: (error: unknown, fallbackMessage: string) => void; // 统一接口错误处理
}

export function useAdminOutletContext() {
  return useOutletContext<AdminOutletContext>();
}
