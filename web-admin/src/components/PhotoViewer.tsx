import { Button, Modal, Select, Space, Tag, Tooltip } from "antd";
import {
  ArrowLeftOutlined,
  ArrowRightOutlined,
  DownloadOutlined,
  MinusOutlined,
  PlusOutlined,
  ReloadOutlined,
  CloseOutlined,
  InfoCircleOutlined,
  PictureOutlined,
  VideoCameraOutlined,
} from "@ant-design/icons";
import { useEffect, useMemo, useRef, useState } from "react";

import type { PhotoItem } from "../types";

interface PhotoViewerProps {
  open: boolean;
  index: number;
  photos: PhotoItem[];
  buildPreviewUrl: (path: string, size?: "thumb" | "viewer") => string;
  buildRawUrl: (path: string) => string;
  onClose: () => void;
  onChangeIndex: (index: number) => void;
  tagSuggestions?: string[];
  onUpdateManualTags?: (photoId: number, tags: string[]) => Promise<void>;
}

function clampZoom(nextZoom: number): number {
  return Math.max(0.5, Math.min(4, nextZoom));
}

function formatFileSize(bytes: number): string {
  if (bytes === 0) return "0 B";
  const k = 1024;
  const sizes = ["B", "KB", "MB", "GB"];
  const i = Math.floor(Math.log(bytes) / Math.log(k));
  return `${(bytes / Math.pow(k, i)).toFixed(1)} ${sizes[i]}`;
}

function formatDateTime(ts: number): string {
  const date = new Date(ts * 1000);
  return date.toLocaleString("zh-CN", {
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
  });
}

export function PhotoViewer({
  open,
  index,
  photos,
  buildPreviewUrl,
  buildRawUrl,
  onClose,
  onChangeIndex,
  tagSuggestions = [],
  onUpdateManualTags,
}: PhotoViewerProps) {
  const [zoom, setZoom] = useState(1);
  const [useRaw, setUseRaw] = useState(false);
  const [showInfo, setShowInfo] = useState(false);
  const [editingTags, setEditingTags] = useState<string[]>([]);
  const [savingTags, setSavingTags] = useState(false);
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const imageRef = useRef<HTMLImageElement | null>(null);

  const photo = photos[index];
  const isVideo = photo?.media_type === "video";

  const previewUrl = useMemo(() => {
    if (!photo) {
      return "";
    }
    return buildPreviewUrl(photo.path, "viewer");
  }, [buildPreviewUrl, photo]);

  const rawUrl = useMemo(() => {
    if (!photo) {
      return "";
    }
    return buildRawUrl(photo.path);
  }, [buildRawUrl, photo]);

  useEffect(() => {
    setZoom(1);
    setUseRaw(false);
    setShowInfo(false);
  }, [index, open]);

  useEffect(() => {
    if (!photo) {
      setEditingTags([]);
      return;
    }
    const manualTags = (photo.tags ?? [])
      .filter((item) => item.source === "manual")
      .map((item) => item.name);
    setEditingTags(Array.from(new Set(manualTags)));
  }, [open, photo]);

  useEffect(() => {
    if (open) {
      return;
    }
    if (videoRef.current) {
      videoRef.current.pause();
    }
  }, [open]);

  useEffect(() => {
    if (!open || !isVideo) {
      return;
    }
    const video = videoRef.current;
    if (!video) {
      return;
    }
    const tryPlay = () => {
      void video.play().catch(() => {});
    };
    if (video.readyState >= 2) {
      tryPlay();
      return;
    }
    video.addEventListener("loadeddata", tryPlay, { once: true });
    return () => {
      video.removeEventListener("loadeddata", tryPlay);
    };
  }, [index, isVideo, open, rawUrl]);

  useEffect(() => {
    if (!open) {
      return;
    }

    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "ArrowLeft") {
        onChangeIndex(Math.max(index - 1, 0));
      } else if (event.key === "ArrowRight") {
        onChangeIndex(Math.min(index + 1, photos.length - 1));
      } else if (event.key === "Escape") {
        onClose();
      } else if (event.key === "+" || event.key === "=") {
        setZoom((v) => clampZoom(v + 0.2));
      } else if (event.key === "-" || event.key === "_") {
        setZoom((v) => clampZoom(v - 0.2));
      } else if (event.key === "0") {
        setZoom(1);
      } else if (event.key === "i" || event.key === "I") {
        setShowInfo((v) => !v);
      }
    };

    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [index, onChangeIndex, onClose, open, photos.length]);

  if (!photo) {
    return null;
  }

  const canPrev = index > 0;
  const canNext = index < photos.length - 1;
  const locationTags = (photo.tags ?? []).filter((item) => item.source === "location");

  const handleSaveTags = async () => {
    if (!onUpdateManualTags || !photo) {
      return;
    }
    try {
      setSavingTags(true);
      await onUpdateManualTags(photo.id, editingTags);
    } finally {
      setSavingTags(false);
    }
  };

  const infoPanel = showInfo && (
    <div
      style={{
        position: "absolute",
        right: 20,
        top: 80,
        width: 280,
        background: "rgba(15, 23, 42, 0.95)",
        backdropFilter: "blur(12px)",
        borderRadius: 12,
        padding: 16,
        color: "#e2e8f0",
        fontSize: 13,
        zIndex: 100,
        boxShadow: "0 8px 32px rgba(0, 0, 0, 0.4)",
      }}
    >
      <div style={{ fontWeight: 600, fontSize: 14, marginBottom: 12, color: "white" }}>
        文件信息
      </div>
      <div style={{ display: "grid", gap: 8 }}>
        <div style={{ display: "flex", justifyContent: "space-between" }}>
          <span style={{ opacity: 0.7 }}>文件名</span>
          <span style={{ textAlign: "right", maxWidth: 160, overflow: "hidden", textOverflow: "ellipsis" }}>
            {photo.file_name}
          </span>
        </div>
        <div style={{ display: "flex", justifyContent: "space-between" }}>
          <span style={{ opacity: 0.7 }}>类型</span>
          <span>{isVideo ? "视频" : "图片"}</span>
        </div>
        <div style={{ display: "flex", justifyContent: "space-between" }}>
          <span style={{ opacity: 0.7 }}>大小</span>
          <span>{formatFileSize(photo.file_size)}</span>
        </div>
        <div style={{ display: "flex", justifyContent: "space-between" }}>
          <span style={{ opacity: 0.7 }}>修改时间</span>
          <span>{formatDateTime(photo.modified_ts)}</span>
        </div>
        {photo.width && photo.height && (
          <div style={{ display: "flex", justifyContent: "space-between" }}>
            <span style={{ opacity: 0.7 }}>尺寸</span>
            <span>{photo.width} × {photo.height}</span>
          </div>
        )}
        {photo.duration_ms && (
          <div style={{ display: "flex", justifyContent: "space-between" }}>
            <span style={{ opacity: 0.7 }}>时长</span>
            <span>{Math.floor(photo.duration_ms / 1000)}秒</span>
          </div>
        )}
        <div style={{ display: "flex", justifyContent: "space-between" }}>
          <span style={{ opacity: 0.7 }}>序号</span>
          <span>{index + 1} / {photos.length}</span>
        </div>
      </div>
    </div>
  );

  return (
    <Modal
      open={open}
      onCancel={() => {
        if (videoRef.current) {
          videoRef.current.pause();
        }
        onClose();
      }}
      footer={null}
      width="96vw"
      className="photo-viewer-modal"
      destroyOnClose
      closable={false}
      styles={{
        body: { padding: 0 },
      }}
    >
      {/* Header */}
      <div
        style={{
          display: "flex",
          alignItems: "center",
          justifyContent: "space-between",
          padding: "16px 20px",
          borderBottom: "1px solid rgba(15, 23, 42, 0.08)",
          background: "rgba(248, 250, 252, 0.8)",
        }}
      >
        <div style={{ display: "flex", alignItems: "center", gap: 12, flex: 1, minWidth: 0 }}>
          {isVideo ? (
            <VideoCameraOutlined style={{ color: "#8b5cf6", fontSize: 18 }} />
          ) : (
            <PictureOutlined style={{ color: "#3b82f6", fontSize: 18 }} />
          )}
          <span
            style={{
              fontWeight: 600,
              fontSize: 15,
              overflow: "hidden",
              textOverflow: "ellipsis",
              whiteSpace: "nowrap",
            }}
            title={photo.file_name}
          >
            {photo.file_name}
          </span>
          <Tag color={isVideo ? "purple" : "blue"}>
            {index + 1} / {photos.length}
          </Tag>
        </div>

        <Space>
          <Tooltip title="文件信息 (I)">
            <Button
              icon={<InfoCircleOutlined />}
              onClick={() => setShowInfo(!showInfo)}
              type={showInfo ? "primary" : "default"}
            />
          </Tooltip>
          <Tooltip title="关闭 (Esc)">
            <Button icon={<CloseOutlined />} onClick={onClose} danger />
          </Tooltip>
        </Space>
      </div>

      {/* Toolbar */}
      <div className="photo-viewer-toolbar">
        <Space wrap>
          <Button
            icon={<ArrowLeftOutlined />}
            onClick={() => onChangeIndex(index - 1)}
            disabled={!canPrev}
          >
            上一张
          </Button>
          <Button
            icon={<ArrowRightOutlined />}
            onClick={() => onChangeIndex(index + 1)}
            disabled={!canNext}
          >
            下一张
          </Button>
          <Button
            icon={<MinusOutlined />}
            onClick={() => setZoom((v) => clampZoom(v - 0.2))}
            disabled={isVideo}
          >
            缩小
          </Button>
          <Button
            icon={<PlusOutlined />}
            onClick={() => setZoom((v) => clampZoom(v + 0.2))}
            disabled={isVideo}
          >
            放大
          </Button>
          <Button
            icon={<ReloadOutlined />}
            onClick={() => setZoom(1)}
            disabled={isVideo}
          >
            重置
          </Button>
          <Button icon={<DownloadOutlined />} href={rawUrl} download>
            下载原文件
          </Button>
        </Space>
      </div>

      <div
        style={{
          padding: "10px 20px",
          borderBottom: "1px solid rgba(15, 23, 42, 0.08)",
          background: "rgba(248, 250, 252, 0.5)",
          display: "flex",
          alignItems: "center",
          gap: 12,
          flexWrap: "wrap",
        }}
      >
        <span style={{ color: "var(--text-sub)", fontSize: 13 }}>地名标签</span>
        {locationTags.length > 0 ? (
          <Space size={4} wrap>
            {locationTags.map((item) => (
              <Tag key={`loc-${item.id}`} color="green" style={{ marginInlineEnd: 0 }}>
                {item.name}
              </Tag>
            ))}
          </Space>
        ) : (
          <span style={{ color: "var(--text-sub)", fontSize: 12 }}>无</span>
        )}
        <span style={{ color: "var(--text-sub)", fontSize: 13, marginLeft: 8 }}>手动标签</span>
        <Select
          mode="tags"
          value={editingTags}
          options={tagSuggestions.map((item) => ({ label: item, value: item }))}
          placeholder="输入手动标签"
          style={{ minWidth: 220 }}
          onChange={(values) => {
            const next = values.map((item) => String(item)).filter((item) => item.trim().length > 0);
            setEditingTags(Array.from(new Set(next)));
          }}
        />
        <Button
          type="primary"
          size="small"
          loading={savingTags}
          onClick={() => void handleSaveTags()}
          disabled={!onUpdateManualTags}
        >
          保存标签
        </Button>
      </div>

      {/* Stage */}
      <div
        className="photo-viewer-stage"
        onWheel={(event) => {
          if (isVideo) {
            return;
          }
          event.preventDefault();
          const delta = event.deltaY > 0 ? -0.1 : 0.1;
          setZoom((v) => clampZoom(v + delta));
        }}
        onDoubleClick={() => setZoom(1)}
        style={{ position: "relative" }}
      >
        {isVideo ? (
          <video
            ref={videoRef}
            src={rawUrl}
            poster={previewUrl}
            autoPlay
            controls
            preload="metadata"
            playsInline
            style={{
              maxWidth: "100%",
              maxHeight: "66vh",
              borderRadius: 8,
              background: "#000",
            }}
          />
        ) : (
          <img
            ref={imageRef}
            src={useRaw ? rawUrl : previewUrl}
            alt={photo.file_name}
            style={{
              maxWidth: "100%",
              maxHeight: "66vh",
              objectFit: "contain",
              transform: `scale(${zoom})`,
              borderRadius: 8,
              cursor: zoom > 1 ? "grab" : "default",
            }}
            onError={() => setUseRaw(true)}
            onMouseDown={(e) => {
              if (zoom > 1) {
                e.currentTarget.style.cursor = "grabbing";
              }
            }}
            onMouseUp={(e) => {
              if (zoom > 1) {
                e.currentTarget.style.cursor = "grab";
              }
            }}
          />
        )}
        {infoPanel}
      </div>

      {/* Zoom indicator */}
      {!isVideo && zoom !== 1 && (
        <div
          style={{
            position: "absolute",
            bottom: 80,
            left: "50%",
            transform: "translateX(-50%)",
            background: "rgba(15, 23, 42, 0.8)",
            color: "white",
            padding: "6px 16px",
            borderRadius: 999,
            fontSize: 13,
            fontWeight: 500,
          }}
        >
          {Math.round(zoom * 100)}%
        </div>
      )}

      {/* Footer hint */}
      <div className="viewer-footer-hint">
        {photo.file_name} · {formatFileSize(photo.file_size)}
        {photo.width && photo.height && ` · ${photo.width}×${photo.height}`}
      </div>
    </Modal>
  );
}
