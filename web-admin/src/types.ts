export interface AdminLoginRequest {
  username: string; // 管理员账号
  password: string; // 管理员密码
}

export interface AdminLoginResponse {
  token: string; // 登录会话 token
  expires_at: number; // token 过期时间（秒级时间戳）
}

export interface AdminMeResponse {
  username: string; // 当前登录用户名
  expires_at: number; // token 过期时间（秒级时间戳）
}

export interface HeicToolStatusResponse {
  available: boolean; // 是否检测到可用 HEIC 工具
  tools: string[]; // 服务端已安装的工具列表
}

export interface ScanResponse {
  scanned_files: number; // 扫描到的总文件数
  image_files: number; // 识别出的图片文件数
}

export interface PhotoItem {
  id: number; // 图片主键 ID
  file_name: string; // 图片文件名
  file_size: number; // 文件字节大小
  modified_ts: number; // 文件修改时间（秒级时间戳）
  path: string; // 后端索引的绝对路径
}

export interface PhotoListResponse {
  page: number; // 当前页码
  page_size: number; // 当前页大小
  items: PhotoItem[]; // 本页图片列表
}

export type PhotoGroupMode = "none" | "day" | "week" | "month" | "year";

export interface PhotoGroup {
  key: string; // 分组唯一键
  label: string; // 分组展示标题
  items: PhotoItem[]; // 组内图片
}
