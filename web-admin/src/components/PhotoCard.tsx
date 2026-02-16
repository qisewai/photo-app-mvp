import { useMemo, useState } from "react";

import type { PhotoItem } from "../types";
import { formatPhotoTime } from "../utils/grouping";

interface PhotoCardProps {
  item: PhotoItem; // 当前图片数据
  index: number; // 全量图片索引，用于打开浏览器
  buildPreviewUrl: (path: string) => string;
  buildRawUrl: (path: string) => string;
  onOpen: (index: number) => void;
}

export function PhotoCard({
  item,
  index,
  buildPreviewUrl,
  buildRawUrl,
  onOpen,
}: PhotoCardProps) {
  const [useRaw, setUseRaw] = useState(false);
  const previewUrl = useMemo(() => buildPreviewUrl(item.path), [buildPreviewUrl, item.path]);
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
      </div>
    </article>
  );
}
