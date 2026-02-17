FROM node:22-bookworm-slim AS web-builder
WORKDIR /app/web-admin

# 先复制依赖清单，提升构建缓存命中率。
COPY web-admin/package.json web-admin/package-lock.json ./
# 这里使用 npm install，避免 package-lock 与 package.json 轻微不同步时构建失败。
RUN npm install

COPY web-admin/ ./
RUN npm run build

FROM rust:1.86-bookworm AS backend-builder
WORKDIR /app/backend

# 复制后端源码并嵌入前端静态资源后进行 release 构建。
COPY backend/Cargo.toml backend/Cargo.lock backend/build.rs ./
COPY backend/src ./src
COPY --from=web-builder /app/web-admin/dist ./web_dist
RUN cargo build --release

FROM debian:bookworm-slim
WORKDIR /app

# 安装运行时依赖：vips/ffmpeg/heif/magick 用于预览图与 HEIC 回退链路。
RUN apt-get update \
  && apt-get install -y --no-install-recommends \
    ca-certificates \
    tzdata \
    curl \
    libvips-tools \
    ffmpeg \
    libheif-examples \
    imagemagick \
  && rm -rf /var/lib/apt/lists/*

COPY --from=backend-builder /app/backend/target/release/photo-backend /usr/local/bin/photo-backend

ENV PHOTO_BIND_ADDR=0.0.0.0:8080
ENV PHOTO_DB_PATH=/data/db/photo.db
ENV PHOTO_PREVIEW_CACHE_DIR=/data/preview_cache
ENV PHOTO_ROOT_DIR=/photos
ENV PHOTO_ADMIN_USER=admin
ENV PHOTO_ADMIN_PASS=admin123

EXPOSE 8080
ENTRYPOINT ["/usr/local/bin/photo-backend"]
