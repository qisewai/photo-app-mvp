import { Button, Modal, Space } from "antd";
import {
  ArrowLeftOutlined,
  ArrowRightOutlined,
  DownloadOutlined,
  MinusOutlined,
  PlusOutlined,
  ReloadOutlined,
} from "@ant-design/icons";
import { useEffect, useMemo, useRef, useState } from "react";

import type { PhotoItem } from "../types";

interface PhotoViewerProps {
  open: boolean; // 弹层是否显示
  index: number; // 当前展示图片索引
  photos: PhotoItem[]; // 已加载图片数据
  buildPreviewUrl: (path: string, size?: "thumb" | "viewer") => string;
  buildRawUrl: (path: string) => string;
  onClose: () => void;
  onChangeIndex: (index: number) => void;
}

function clampZoom(nextZoom: number): number {
  return Math.max(0.5, Math.min(4, nextZoom));
}

export function PhotoViewer({
  open,
  index,
  photos,
  buildPreviewUrl,
  buildRawUrl,
  onClose,
  onChangeIndex,
}: PhotoViewerProps) {
  const [zoom, setZoom] = useState(1);
  const [useRaw, setUseRaw] = useState(false);
  const videoRef = useRef<HTMLVideoElement | null>(null);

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
  }, [index, open]);

  useEffect(() => {
    if (open) {
      return;
    }
    if (videoRef.current) {
      // 关闭弹层时强制暂停，避免隐藏后仍有音频播放。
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
    // 打开详情或切换到视频时尝试自动播放（可能受浏览器自动播放策略限制）。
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
      title={
        <div className="photo-viewer-title" title={photo.file_name}>
          {photo.file_name}
        </div>
      }
    >
      <div className="photo-viewer-toolbar">
        <Space wrap>
          <Button icon={<ArrowLeftOutlined />} onClick={() => onChangeIndex(index - 1)} disabled={!canPrev}>
            上一张
          </Button>
          <Button icon={<ArrowRightOutlined />} onClick={() => onChangeIndex(index + 1)} disabled={!canNext}>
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
          <Button icon={<ReloadOutlined />} onClick={() => setZoom(1)} disabled={isVideo}>
            重置
          </Button>
          <Button
            icon={<DownloadOutlined />}
            href={rawUrl}
            download
          >
            下载原文件
          </Button>
        </Space>
      </div>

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
          />
        ) : (
          <img
            src={useRaw ? rawUrl : previewUrl}
            alt={photo.file_name}
            style={{ transform: `scale(${zoom})` }}
            onError={() => setUseRaw(true)}
          />
        )}
      </div>
    </Modal>
  );
}
