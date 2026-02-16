package com.example.photoapp.data

data class ScanRequest(
    val root_path: String? = null // 扫描根目录，为空时后端使用默认目录
)

data class ScanResponse(
    val scanned_files: Int, // 扫描到的文件总数
    val image_files: Int // 识别为图片的文件数
)

data class PhotoListResponse(
    val page: Int, // 当前页码
    val page_size: Int, // 每页数量
    val items: List<PhotoItem> // 照片列表
)

data class PhotoItem(
    val id: Long, // 照片主键 ID
    val file_name: String, // 文件名
    val file_size: Long, // 文件字节数
    val modified_ts: Long, // 文件修改时间戳（秒）
    val path: String // 文件绝对路径
)
