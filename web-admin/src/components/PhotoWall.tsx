import { useVirtualizer } from "@tanstack/react-virtual";
import { memo, useEffect, useMemo, useRef, useState } from "react";

import type { PhotoGroupMode, PhotoItem } from "../types";
import { formatGroupLabel } from "../utils/grouping";
import { PhotoCard } from "./PhotoCard";

interface PhotoWallProps {
  photos: PhotoItem[]; // 全量已加载图片
  groupMode: PhotoGroupMode; // 当前分组模式
  buildPreviewUrl: (path: string, size?: "thumb" | "viewer") => string;
  buildRawUrl: (path: string) => string;
  onOpenPhoto: (index: number) => void;
  hasNextPage: boolean; // 是否还有下一页
  isFetchingNextPage: boolean; // 是否正在拉取下一页
  onLoadMore: () => void; // 拉取下一页回调
}

const OVERSCAN_ROWS = 12;
const PREFETCH_AHEAD_ROWS = 12;

function PhotoWallImpl({
  photos,
  groupMode,
  buildPreviewUrl,
  buildRawUrl,
  onOpenPhoto,
  hasNextPage,
  isFetchingNextPage,
  onLoadMore,
}: PhotoWallProps) {
  const wrapperRef = useRef<HTMLDivElement | null>(null);
  const viewportRef = useRef<HTMLDivElement | null>(null);
  const prefetchedUrlsRef = useRef<Set<string>>(new Set()); // 已预取过的缩略图 URL
  const [containerWidth, setContainerWidth] = useState(0);

  // 监听容器宽度，驱动网格列数计算
  useEffect(() => {
    const wrapper = wrapperRef.current;
    if (!wrapper) {
      return;
    }

    const update = () => {
      setContainerWidth(wrapper.clientWidth);
    };

    update();
    const wrapperObserver = new ResizeObserver(update);
    wrapperObserver.observe(wrapper);

    return () => {
      wrapperObserver.disconnect();
    };
  }, []);

  const gap = containerWidth > 0 && containerWidth < 640 ? 10 : 12;
  const minCardWidth = containerWidth > 0 && containerWidth < 640 ? 140 : 190;
  const columnCount = Math.max(1, Math.floor((Math.max(containerWidth, minCardWidth) + gap) / (minCardWidth + gap)));
  const rowCount = Math.ceil(photos.length / columnCount);

  const cardWidth = useMemo(() => {
    if (containerWidth <= 0) {
      return minCardWidth;
    }
    return (containerWidth - gap * (columnCount - 1)) / columnCount;
  }, [columnCount, containerWidth, gap, minCardWidth]);

  const metaHeight = groupMode === "none" ? 58 : 76;
  const rowHeight = Math.round(cardWidth * 0.75 + metaHeight + 2);
  const rowSize = rowHeight + gap;
  const rowVirtualizer = useVirtualizer({
    count: rowCount,
    getScrollElement: () => viewportRef.current,
    estimateSize: () => rowSize,
    overscan: OVERSCAN_ROWS,
  });
  const virtualRows = rowVirtualizer.getVirtualItems();

  // 行高估算变化时，通知虚拟列表重新测量
  useEffect(() => {
    rowVirtualizer.measure();
  }, [rowSize, rowVirtualizer]);

  useEffect(() => {
    const lastRow = virtualRows[virtualRows.length - 1];
    if (!lastRow) {
      return;
    }
    if (lastRow.index >= rowCount - 2 && hasNextPage && !isFetchingNextPage) {
      onLoadMore();
    }
  }, [hasNextPage, isFetchingNextPage, onLoadMore, rowCount, virtualRows]);

  // 预取可视区前方若干行缩略图，减少滚动到新区域时的空白等待
  useEffect(() => {
    if (virtualRows.length === 0 || photos.length === 0) {
      return;
    }

    const lastVisibleRow = virtualRows.at(-1);
    if (!lastVisibleRow) {
      return;
    }
    const lastVisible = lastVisibleRow.index;
    const prefetchEnd = Math.min(rowCount - 1, lastVisible + PREFETCH_AHEAD_ROWS);

    for (let row = lastVisible + 1; row <= prefetchEnd; row += 1) {
      const start = row * columnCount;
      const end = Math.min(start + columnCount, photos.length);

      for (let i = start; i < end; i += 1) {
        const photo = photos[i];
        if (!photo) {
          continue;
        }
        const url = buildPreviewUrl(photo.path, "thumb");
        if (prefetchedUrlsRef.current.has(url)) {
          continue;
        }
        prefetchedUrlsRef.current.add(url);
        const image = new Image();
        image.decoding = "async";
        image.src = url;
      }
    }

    // 防止集合无限增长，达到阈值后清空重新累计
    if (prefetchedUrlsRef.current.size > 6000) {
      prefetchedUrlsRef.current.clear();
    }
  }, [buildPreviewUrl, columnCount, photos, rowCount, virtualRows]);

  if (photos.length === 0) {
    return <div className="photo-empty">暂无图片，先执行一次目录扫描。</div>;
  }

  return (
    <div className="photo-wall" ref={wrapperRef}>
      <div
        className="photo-wall-viewport"
        ref={viewportRef}
      >
        <div
          className="photo-wall-inner"
          style={{
            height: rowVirtualizer.getTotalSize(),
          }}
        >
          {virtualRows.map((row) => {
            const start = row.index * columnCount;
            const rowItems = photos.slice(start, Math.min(start + columnCount, photos.length));

            return (
              <div
                key={row.key}
                className="photo-grid-row"
                style={{
                  transform: `translateY(${row.start}px)`,
                  gridTemplateColumns: `repeat(${columnCount}, minmax(0, 1fr))`,
                  columnGap: `${gap}px`,
                  height: rowHeight,
                }}
              >
                {rowItems.map((item, offset) => {
                  const index = start + offset;
                  return (
                    <PhotoCard
                      key={item.id}
                      item={item}
                      index={index}
                      groupLabel={formatGroupLabel(groupMode, item.modified_ts)}
                      buildPreviewUrl={buildPreviewUrl}
                      buildRawUrl={buildRawUrl}
                      onOpen={onOpenPhoto}
                    />
                  );
                })}
              </div>
            );
          })}
        </div>
      </div>

      <div className="infinite-sentinel">
        {isFetchingNextPage ? "正在加载更多图片..." : hasNextPage ? "继续下滑加载更多" : "已加载全部图片"}
      </div>
    </div>
  );
}

export const PhotoWall = memo(PhotoWallImpl);
