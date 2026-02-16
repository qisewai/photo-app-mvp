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
  const previewUrl = useMemo(
    () => buildPreviewUrl(item.path, "thumb"),
    [buildPreviewUrl, item.path]
  );
  const rawUrl = useMemo(() => buildRawUrl(item.path), [buildRawUrl, item.path]);

  return (
    <article className="photo-card" onClick={() => onOpen(index)} role="button" tabIndex={0}>
      <div className="photo-card-media">
        <img
          src={useRaw ? rawUrl : previewUrl}
          alt={item.file_name}
          loading="lazy"
          decoding="async"
          onError={() => setUseRaw(true)}
        />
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
