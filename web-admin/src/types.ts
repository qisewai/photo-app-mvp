export interface AdminLoginRequest {
  username: string; // 管理员账号
  password: string; // 管理员密码
}

export interface AdminLoginResponse {
  token: string; // 登录会话 token
  expires_at: number; // token 过期时间（秒级时间戳）
}

export interface AdminMeResponse {
  user_id: number; // 当前登录用户 ID
  username: string; // 当前登录用户名
  is_admin: boolean; // 是否管理员
  expires_at: number; // token 过期时间（秒级时间戳）
}

export interface HeicToolStatusResponse {
  available: boolean; // 是否检测到可用预览工具（当前要求 vipsthumbnail）
  tools: string[]; // 服务端已安装的预览工具列表
}

export interface ScanResponse {
  scanned_files: number; // 扫描到的总文件数
  media_files: number; // 识别出的媒体文件数
}

export interface ScanJobItem {
  job_id: string; // 任务 ID
  user_id: number; // 任务所属用户 ID
  trigger: "manual" | "auto"; // 触发方式
  status: "queued" | "running" | "success" | "failed" | "stopped"; // 任务状态
  root_path: string | null; // 指定扫描目录，null 表示按已配置目录扫描
  queued_at: number; // 任务创建时间（秒级时间戳）
  started_at: number | null; // 任务开始时间（秒级时间戳）
  finished_at: number | null; // 任务结束时间（秒级时间戳）
  current_file: string | null; // 当前扫描文件
  scanned_files: number; // 已扫描文件数（含非图片）
  media_files: number; // 已识别媒体数
  indexed_files: number; // 新增索引文件数
  updated_files: number; // 更新索引文件数
  removed_files: number; // 删除索引文件数
  deduped_files: number; // 去重跳过文件数
  stop_requested: boolean; // 是否已请求停止
  stop_requested_at: number | null; // 请求停止时间
  error_message: string | null; // 失败错误信息
}

export interface GeoTagJobItem {
  job_id: string; // 地名标签任务 ID
  user_id: number; // 任务所属用户 ID
  status: "queued" | "running" | "success" | "failed" | "stopped"; // 任务状态
  queued_at: number; // 排队时间（秒级时间戳）
  started_at: number | null; // 开始时间（秒级时间戳）
  finished_at: number | null; // 完成时间（秒级时间戳）
  total: number; // 总待处理数量
  processed: number; // 已处理数量
  success: number; // 成功数量
  failed: number; // 失败数量
  current_photo_id: number | null; // 当前处理照片 ID
  stop_requested: boolean; // 是否请求停止
  error_message: string | null; // 错误信息
}

export interface TagItem {
  id: number; // 标签 ID
  name: string; // 标签名称
  source: "manual" | "location"; // 标签来源
}

export interface PhotoItem {
  id: number; // 图片主键 ID
  file_name: string; // 图片文件名
  file_size: number; // 文件字节大小
  modified_ts: number; // 文件修改时间（秒级时间戳）
  path: string; // 后端索引的绝对路径
  media_type: "image" | "video"; // 媒体类型
  duration_ms: number | null; // 视频时长（毫秒）
  width: number | null; // 媒体宽度
  height: number | null; // 媒体高度
  tags?: TagItem[]; // 标签列表
  location_label?: string | null; // 地名标签文本
}

export interface PhotoListResponse {
  page: number; // 当前页码
  page_size: number; // 当前页大小
  items: PhotoItem[]; // 本页图片列表
}

export interface GeoPhotoItem extends PhotoItem {
  latitude: number; // 拍摄纬度
  longitude: number; // 拍摄经度
}

export interface GeoPhotoResponse {
  items: GeoPhotoItem[]; // 地图范围内的照片点位
  total_in_bbox: number; // 当前视野内的照片总数（未截断）
  truncated: boolean; // 是否因接口上限被截断
}

export interface RootItem {
  id: number; // 目录记录 ID
  root_path: string; // 扫描目录绝对路径
  enabled: boolean; // 是否启用
  updated_at: number; // 最后更新时间（秒级时间戳）
}

export interface ScanSettingResponse {
  enabled: boolean; // 是否启用定时扫描
  interval_secs: number; // 扫描间隔（秒）
  next_scan_at: number; // 下次计划扫描时间（秒级时间戳）
}

export interface ScanSettingUpdateRequest {
  enabled?: boolean; // 是否启用定时扫描
  interval_secs?: number; // 扫描间隔（秒）
}

export interface UserItem {
  id: number; // 用户 ID
  username: string; // 用户名
  is_admin: boolean; // 是否管理员
  auto_scan_enabled: boolean; // 是否启用定时扫描
  scan_interval_secs: number; // 当前扫描间隔（秒）
}

export interface UserCreateRequest {
  username: string; // 新用户名称
  password: string; // 新用户密码
  is_admin?: boolean; // 是否创建为管理员
}

export interface SystemDiskInfo {
  name: string; // 磁盘名称
  mount_point: string; // 挂载点
  file_system: string; // 文件系统类型
  total_bytes: number; // 总容量（字节）
  available_bytes: number; // 可用容量（字节）
  used_bytes: number; // 已用容量（字节）
}

export interface SystemInfoResponse {
  hostname: string; // 主机名
  os_name: string; // 操作系统名称
  os_version: string; // 操作系统版本
  kernel_version: string; // 内核版本
  uptime_secs: number; // 系统运行秒数
  cpu_cores: number; // CPU 核心数
  cpu_usage_percent: number; // CPU 平均占用
  total_memory_bytes: number; // 总内存（字节）
  used_memory_bytes: number; // 已用内存（字节）
  total_swap_bytes: number; // 交换分区总量（字节）
  used_swap_bytes: number; // 交换分区已用（字节）
  process_memory_bytes: number; // 本程序常驻内存（字节）
  process_virtual_memory_bytes: number; // 本程序虚拟内存（字节）
  process_cpu_usage_percent: number; // 本程序 CPU 占用
  disks: SystemDiskInfo[]; // 磁盘信息
}

export type PhotoGroupMode = "none" | "day" | "week" | "month" | "year";

export interface PhotoGroup {
  key: string; // 分组唯一键
  label: string; // 分组展示标题
  items: PhotoItem[]; // 组内图片
}
