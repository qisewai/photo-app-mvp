import { memo, useMemo, useState } from "react";

import type { PhotoItem } from "../types";
import { formatPhotoTime } from "../utils/grouping";

interface PhotoCardProps {
  item: PhotoItem; // 当前图片数据
  index: number; // 全量图片索引，用于打开浏览器
  groupLabel: string | null; // 当前分组标签（统一网格展示）
  buildPreviewUrl: (path: string, size?: "thumb" | "viewer") => string;
  buildRawUrl: (path: string) => string;
  onOpen: (index: number) => void;
}

function PhotoCardImpl({
  item,
  index,
  groupLabel,
  buildPreviewUrl,
  buildRawUrl,
  onOpen,
}: PhotoCardProps) {
  const [useRaw, setUseRaw] = useState(false);
  const [imgLoaded, setImgLoaded] = useState(false);
  const previewUrl = useMemo(
    () => buildPreviewUrl(item.path, "thumb"),
    [buildPreviewUrl, item.path]
  );
  const rawUrl = useMemo(() => buildRawUrl(item.path), [buildRawUrl, item.path]);
  const isVideo = item.media_type === "video";
  const durationLabel = useMemo(() => {
    if (!isVideo || !item.duration_ms || item.duration_ms <= 0) {
      return null;
    }
    const totalSeconds = Math.floor(item.duration_ms / 1000);
    const minutes = Math.floor(totalSeconds / 60);
    const seconds = totalSeconds % 60;
    return `${String(minutes).padStart(2, "0")}:${String(seconds).padStart(2, "0")}`;
  }, [isVideo, item.duration_ms]);

  return (
    <article className="photo-card" onClick={() => onOpen(index)} role="button" tabIndex={0}>
      <div className="photo-card-media">
        <img
          className={imgLoaded ? "img-loaded" : undefined}
          src={useRaw ? rawUrl : previewUrl}
          alt={item.file_name}
          loading="lazy"
          decoding="async"
          onLoad={() => setImgLoaded(true)}
          onError={() => setUseRaw(true)}
        />
        {isVideo ? (
          <div className="photo-card-video-badge">
            <span>视频</span>
            {durationLabel ? <span>{durationLabel}</span> : null}
          </div>
        ) : null}
      </div>
      <div className="photo-card-meta">
        <div className="photo-card-name" title={item.file_name}>
          {item.file_name}
        </div>
        <div className="photo-card-time">{formatPhotoTime(item.modified_ts)}</div>
        {groupLabel && <div className="photo-card-group">{groupLabel}</div>}
      </div>
    </article>
  );
}

export const PhotoCard = memo(PhotoCardImpl);
