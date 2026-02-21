import { useVirtualizer } from "@tanstack/react-virtual";
import { memo, useCallback, useEffect, useMemo, useRef, useState, type MouseEvent } from "react";

import type { PhotoGroupMode, PhotoItem } from "../types";
import { getGroupMeta } from "../utils/grouping";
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

const OVERSCAN_ROWS = 6;
const MARKER_HEIGHT = 34;

interface RowMarker {
  key: string; // 分组唯一键
  label: string; // 分组显示文案
}

interface WallRow {
  key: string; // 行唯一键
  itemIndices: number[]; // 行内图片索引列表
  marker: RowMarker | null; // 仅首行展示分组时间节点
  size: number; // 虚拟行估算高度（含底部 gap）
}

interface TimelineMarker {
  key: string; // 与分组键保持一致
  label: string; // 时间文本
  offset: number; // 在虚拟列表中的滚动偏移
  ratio: number; // 在总高度中的比例位置
}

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
  const [containerWidth, setContainerWidth] = useState(0);
  const [scrollTop, setScrollTop] = useState(0);
  const [viewportHeight, setViewportHeight] = useState(0);
  const [hoveredTimelineKey, setHoveredTimelineKey] = useState<string | null>(null);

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

  const cardWidth = useMemo(() => {
    if (containerWidth <= 0) {
      return minCardWidth;
    }
    return (containerWidth - gap * (columnCount - 1)) / columnCount;
  }, [columnCount, containerWidth, gap, minCardWidth]);

  const metaHeight = groupMode === "none" ? 58 : 76;
  const rowHeight = Math.round(cardWidth * 0.75 + metaHeight + 2);
  const markerHeight = groupMode === "none" ? 0 : MARKER_HEIGHT;
  const fallbackRowSize = rowHeight + gap;

  const rows = useMemo<WallRow[]>(() => {
    if (photos.length === 0) {
      return [];
    }

    const nextRows: WallRow[] = [];
    let currentGroupKey = "";
    let currentItemIndices: number[] = [];
    let pendingMarker: RowMarker | null = null;

    const pushRow = () => {
      if (currentItemIndices.length === 0) {
        return;
      }
      const size = rowHeight + gap + (pendingMarker ? markerHeight : 0);
      nextRows.push({
        key: `${currentItemIndices[0]}-${currentItemIndices[currentItemIndices.length - 1]}`,
        itemIndices: currentItemIndices,
        marker: pendingMarker,
        size,
      });
      currentItemIndices = [];
      pendingMarker = null;
    };

    for (const [index, item] of photos.entries()) {
      const groupMeta = getGroupMeta(groupMode, item.modified_ts);
      const isNewGroup = groupMeta.key !== currentGroupKey;

      if (isNewGroup) {
        pushRow();
        currentGroupKey = groupMeta.key;
        pendingMarker =
          groupMode === "none"
            ? null
            : {
                key: currentGroupKey,
                label: groupMeta.label,
              };
      } else if (currentItemIndices.length >= columnCount) {
        pushRow();
      }

      currentItemIndices.push(index);
    }

    pushRow();
    return nextRows;
  }, [columnCount, gap, groupMode, markerHeight, photos, rowHeight]);

  const rowCount = rows.length;

  const rowOffsets = useMemo(() => {
    const offsets = new Array<number>(rows.length);
    let current = 0;
    for (let index = 0; index < rows.length; index += 1) {
      const row = rows[index];
      if (!row) {
        continue;
      }
      offsets[index] = current;
      current += row.size;
    }
    return { offsets, totalSize: current };
  }, [rows]);

  const timelineMarkers = useMemo<TimelineMarker[]>(() => {
    if (groupMode === "none" || rows.length === 0) {
      return [];
    }
    const total = Math.max(1, rowOffsets.totalSize);
    const points: TimelineMarker[] = [];
    for (let rowIndex = 0; rowIndex < rows.length; rowIndex += 1) {
      const row = rows[rowIndex];
      const offset = rowOffsets.offsets[rowIndex] ?? 0;
      if (!row?.marker) {
        continue;
      }
      points.push({
        key: row.marker.key,
        label: row.marker.label,
        offset,
        ratio: offset / total,
      });
    }
    return points;
  }, [groupMode, rowOffsets.offsets, rowOffsets.totalSize, rows]);

  const activeTimelineKey = useMemo(() => {
    const first = timelineMarkers[0];
    if (!first) {
      return null;
    }
    let active = first.key;
    for (const marker of timelineMarkers) {
      if (marker.offset <= scrollTop + 1) {
        active = marker.key;
      } else {
        break;
      }
    }
    return active;
  }, [scrollTop, timelineMarkers]);

  const hoveredTimeline = useMemo(() => {
    if (!hoveredTimelineKey) {
      return null;
    }
    return timelineMarkers.find((item) => item.key === hoveredTimelineKey) ?? null;
  }, [hoveredTimelineKey, timelineMarkers]);

  const findNearestMarker = useCallback(
    (ratio: number) => {
      const first = timelineMarkers[0];
      if (!first) {
        return null;
      }
      let nearest = first;
      let minDistance = Math.abs(nearest.ratio - ratio);
      for (let index = 1; index < timelineMarkers.length; index += 1) {
        const marker = timelineMarkers[index];
        if (!marker) {
          continue;
        }
        const distance = Math.abs(marker.ratio - ratio);
        if (distance < minDistance) {
          nearest = marker;
          minDistance = distance;
        }
      }
      return nearest;
    },
    [timelineMarkers]
  );

  const handleTimelineMove = useCallback(
    (event: MouseEvent<HTMLDivElement>) => {
      const rect = event.currentTarget.getBoundingClientRect();
      if (rect.height <= 0) {
        return;
      }
      const ratio = Math.min(1, Math.max(0, (event.clientY - rect.top) / rect.height));
      const marker = findNearestMarker(ratio);
      setHoveredTimelineKey(marker?.key ?? null);
    },
    [findNearestMarker]
  );

  const rowVirtualizer = useVirtualizer({
    count: rowCount,
    getScrollElement: () => viewportRef.current,
    estimateSize: (index) => rows[index]?.size ?? fallbackRowSize,
    overscan: OVERSCAN_ROWS,
  });
  const virtualRows = rowVirtualizer.getVirtualItems();

  const scrollToMarker = useCallback(
    (marker: TimelineMarker) => {
      rowVirtualizer.scrollToOffset(marker.offset, { align: "start" });
    },
    [rowVirtualizer]
  );

  const handleTimelineClick = useCallback(
    (event: MouseEvent<HTMLDivElement>) => {
      const rect = event.currentTarget.getBoundingClientRect();
      if (rect.height <= 0) {
        return;
      }
      const ratio = Math.min(1, Math.max(0, (event.clientY - rect.top) / rect.height));
      const marker = findNearestMarker(ratio);
      if (!marker) {
        return;
      }
      setHoveredTimelineKey(marker.key);
      scrollToMarker(marker);
    },
    [findNearestMarker, scrollToMarker]
  );

  // 行高估算变化时，通知虚拟列表重新测量
  useEffect(() => {
    rowVirtualizer.measure();
  }, [rowVirtualizer, rows]);

  useEffect(() => {
    const viewport = viewportRef.current;
    if (!viewport) {
      return;
    }

    const handleScroll = () => {
      setScrollTop(viewport.scrollTop);
      setViewportHeight(viewport.clientHeight);
    };
    handleScroll();
    viewport.addEventListener("scroll", handleScroll, { passive: true });
    return () => {
      viewport.removeEventListener("scroll", handleScroll);
    };
  }, [rowCount]);

  useEffect(() => {
    const lastRow = virtualRows[virtualRows.length - 1];
    if (!lastRow) {
      return;
    }
    if (lastRow.index >= rowCount - 2 && hasNextPage && !isFetchingNextPage) {
      onLoadMore();
    }
  }, [hasNextPage, isFetchingNextPage, onLoadMore, rowCount, virtualRows]);

  const showInfiniteHint = useMemo(() => {
    if (!hasNextPage && !isFetchingNextPage) {
      return false;
    }
    const totalHeight = rowVirtualizer.getTotalSize();
    const threshold = Math.max(120, rowHeight);
    return scrollTop + viewportHeight >= totalHeight - threshold;
  }, [hasNextPage, isFetchingNextPage, rowHeight, rowVirtualizer, scrollTop, viewportHeight]);

  if (photos.length === 0) {
    return <div className="photo-empty">暂无媒体文件，先执行一次目录扫描。</div>;
  }

  return (
    <div className="photo-wall" ref={wrapperRef}>
      <div className="photo-wall-viewport" ref={viewportRef}>
        <div
          className="photo-wall-inner"
          style={{
            height: rowVirtualizer.getTotalSize(),
          }}
        >
          {virtualRows.map((row) => {
            const rowMeta = rows[row.index];
            if (!rowMeta) {
              return null;
            }
            const visualHeight = rowMeta.size - gap;

            return (
              <div
                key={row.key}
                className="photo-grid-row"
                style={{
                  transform: `translateY(${row.start}px)`,
                  height: visualHeight,
                }}
              >
                {rowMeta.marker && (
                  <div className="photo-group-marker" title={rowMeta.marker.label}>
                    <span className="photo-group-marker-dot" />
                    <span>{rowMeta.marker.label}</span>
                  </div>
                )}
                <div
                  className="photo-grid-row-cards"
                  style={{
                    gridTemplateColumns: `repeat(${columnCount}, minmax(0, 1fr))`,
                    columnGap: `${gap}px`,
                  }}
                >
                  {rowMeta.itemIndices.map((itemIndex) => {
                    const item = photos[itemIndex];
                    if (!item) {
                      return null;
                    }
                    return (
                      <PhotoCard
                        key={item.id}
                        item={item}
                        index={itemIndex}
                        groupLabel={null}
                        buildPreviewUrl={buildPreviewUrl}
                        buildRawUrl={buildRawUrl}
                        onOpen={onOpenPhoto}
                      />
                    );
                  })}
                </div>
              </div>
            );
          })}
        </div>
      </div>

      {showInfiniteHint && (
        <div className="infinite-sentinel">
          {isFetchingNextPage ? "正在加载更多图片..." : "继续下滑加载更多"}
        </div>
      )}

      {timelineMarkers.length > 0 && (
        <div className="photo-date-progress">
          <div
            className="photo-date-rail"
            onMouseMove={handleTimelineMove}
            onMouseLeave={() => setHoveredTimelineKey(null)}
            onClick={handleTimelineClick}
          >
            {timelineMarkers.map((marker) => (
              <button
                key={marker.key}
                type="button"
                className={`photo-date-dot${activeTimelineKey === marker.key ? " is-active" : ""}${
                  hoveredTimelineKey === marker.key ? " is-hovered" : ""
                }`}
                style={{ top: `${marker.ratio * 100}%` }}
                title={marker.label}
                aria-label={`定位到 ${marker.label}`}
                onClick={(event) => {
                  event.stopPropagation();
                  setHoveredTimelineKey(marker.key);
                  scrollToMarker(marker);
                }}
              />
            ))}
            {hoveredTimeline && (
              <div className="photo-date-tooltip" style={{ top: `${hoveredTimeline.ratio * 100}%` }}>
                {hoveredTimeline.label}
              </div>
            )}
          </div>
        </div>
      )}
    </div>
  );
}

export const PhotoWall = memo(PhotoWallImpl);
