import type { PhotoGroup, PhotoGroupMode, PhotoItem } from "../types";
import { PhotoCard } from "./PhotoCard";

interface PhotoWallProps {
  photos: PhotoItem[]; // 全量已加载图片
  groups: PhotoGroup[]; // 按时间分组后的图片
  groupMode: PhotoGroupMode; // 当前分组模式
  indexMap: Map<number, number>; // 图片 ID 到全量索引映射
  buildPreviewUrl: (path: string) => string;
  buildRawUrl: (path: string) => string;
  onOpenPhoto: (index: number) => void;
}

export function PhotoWall({
  photos,
  groups,
  groupMode,
  indexMap,
  buildPreviewUrl,
  buildRawUrl,
  onOpenPhoto,
}: PhotoWallProps) {
  if (photos.length === 0) {
    return <div className="photo-empty">暂无图片，先执行一次目录扫描。</div>;
  }

  return (
    <div className="photo-wall">
      {groups.map((group) => (
        <section className="photo-group" key={group.key}>
          {groupMode !== "none" && (
            <header className="photo-group-head">
              <h3>{group.label}</h3>
              <span>{group.items.length} 张</span>
            </header>
          )}
          <div className="photo-grid">
            {group.items.map((item) => {
              const index = indexMap.get(item.id);
              if (index === undefined) {
                return null;
              }
              return (
                <PhotoCard
                  key={item.id}
                  item={item}
                  index={index}
                  buildPreviewUrl={buildPreviewUrl}
                  buildRawUrl={buildRawUrl}
                  onOpen={onOpenPhoto}
                />
              );
            })}
          </div>
        </section>
      ))}
    </div>
  );
}
