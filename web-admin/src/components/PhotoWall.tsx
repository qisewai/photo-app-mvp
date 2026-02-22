import { useVirtualizer } from "@tanstack/react-virtual";
import { Tag } from "antd";
import {
  FileImageOutlined,
  VideoCameraOutlined,
} from "@ant-design/icons";
import { memo, useCallback, useEffect, useMemo, useRef, useState, type MouseEvent } from "react";

import type { PhotoGroupMode, PhotoItem } from "../types";
import { formatPhotoTime, getGroupMeta } from "../utils/grouping";
import { PhotoCard } from "./PhotoCard";

interface PhotoWallProps {
  photos: PhotoItem[];
  groupMode: PhotoGroupMode;
  viewMode?: "grid" | "list";
  buildPreviewUrl: (path: string, size?: "thumb" | "viewer") => string;
  buildRawUrl: (path: string) => string;
  onOpenPhoto: (index: number) => void;
  hasNextPage: boolean;
  isFetchingNextPage: boolean;
  onLoadMore: () => void;
}

const OVERSCAN_ROWS = 6;
const MARKER_HEIGHT = 34;

interface RowMarker {
  key: string;
  label: string;
}

interface WallRow {
  key: string;
  itemIndices: number[];
  marker: RowMarker | null;
  size: number;
}

interface TimelineMarker {
  key: string;
  label: string;
  offset: number;
  ratio: number;
}

function formatFileSize(bytes: number): string {
  if (bytes === 0) return "0 B";
  const k = 1024;
  const sizes = ["B", "KB", "MB", "GB"];
  const i = Math.floor(Math.log(bytes) / Math.log(k));
  return `${(bytes / Math.pow(k, i)).toFixed(1)} ${sizes[i]}`;
}

function PhotoWallImpl({
  photos,
  groupMode,
  viewMode = "grid",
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

  // Listen for container width changes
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

  // Grid configuration
  const gap = containerWidth > 0 && containerWidth < 640 ? 12 : 16;
  const minCardWidth = containerWidth > 0 && containerWidth < 640 ? 140 : 180;
  const columnCount = Math.max(1, Math.floor((Math.max(containerWidth, minCardWidth) + gap) / (minCardWidth + gap)));

  const cardWidth = useMemo(() => {
    if (containerWidth <= 0) {
      return minCardWidth;
    }
    return (containerWidth - gap * (columnCount - 1)) / columnCount;
  }, [columnCount, containerWidth, gap, minCardWidth]);

  const metaHeight = groupMode === "none" ? 64 : 82;
  const rowHeight = Math.round(cardWidth * 0.75 + metaHeight + 2);
  const markerHeight = groupMode === "none" ? 0 : MARKER_HEIGHT;
  const listItemHeight = 72;
  const fallbackRowSize = viewMode === "list" ? listItemHeight + gap : rowHeight + gap;

  const rows = useMemo<WallRow[]>(() => {
    if (photos.length === 0) {
      return [];
    }

    if (viewMode === "list") {
      // List view: each row is a single photo
      const nextRows: WallRow[] = [];
      let currentGroupKey = "";

      for (let index = 0; index < photos.length; index++) {
        const item = photos[index];
        if (!item) continue;
        const groupMeta = getGroupMeta(groupMode, item.modified_ts);
        const isNewGroup = groupMeta.key !== currentGroupKey;

        if (isNewGroup && groupMode !== "none") {
          currentGroupKey = groupMeta.key;
          nextRows.push({
            key: `marker-${groupMeta.key}`,
            itemIndices: [],
            marker: { key: groupMeta.key, label: groupMeta.label },
            size: markerHeight,
          });
        }

        nextRows.push({
          key: `item-${item.id}`,
          itemIndices: [index],
          marker: null,
          size: listItemHeight,
        });
      }
      return nextRows;
    }

    // Grid view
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
      if (!item) continue;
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
  }, [columnCount, gap, groupMode, listItemHeight, markerHeight, photos, rowHeight, viewMode]);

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

  // Notify virtualizer when row heights change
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
    const threshold = Math.max(120, viewMode === "list" ? listItemHeight : rowHeight);
    return scrollTop + viewportHeight >= totalHeight - threshold;
  }, [hasNextPage, isFetchingNextPage, listItemHeight, rowHeight, rowVirtualizer, scrollTop, viewportHeight, viewMode]);

  const renderListRow = (row: WallRow, style: React.CSSProperties) => {
    if (row.marker) {
      return (
        <div
          key={row.key}
          className="photo-group-marker"
          style={{ ...style, position: "absolute", left: 0, right: 0 }}
          title={row.marker.label}
        >
          <span className="photo-group-marker-dot" />
          <span>{row.marker.label}</span>
        </div>
      );
    }

    const itemIndex = row.itemIndices[0];
    if (itemIndex === undefined) return null;
    const item = photos[itemIndex];
    if (!item) return null;

    const isVideo = item.media_type === "video";
    const durationLabel = isVideo && item.duration_ms
      ? `${Math.floor(item.duration_ms / 60000)}:${String(Math.floor((item.duration_ms % 60000) / 1000)).padStart(2, "0")}`
      : null;

    return (
      <div
        key={row.key}
        className="photo-list-item"
        style={{
          ...style,
          position: "absolute",
          left: 0,
          right: 0,
          display: "flex",
          alignItems: "center",
          padding: "12px 16px",
          gap: 16,
          cursor: "pointer",
          borderBottom: "1px solid rgba(15, 23, 42, 0.06)",
          background: "white",
          transition: "background 0.15s",
        }}
        onClick={() => onOpenPhoto(itemIndex)}
        onMouseEnter={(e) => { e.currentTarget.style.background = "rgba(59, 130, 246, 0.04)"; }}
        onMouseLeave={(e) => { e.currentTarget.style.background = "white"; }}
      >
        <div
          style={{
            width: 48,
            height: 48,
            borderRadius: 8,
            overflow: "hidden",
            background: "#f1f5f9",
            flexShrink: 0,
            display: "flex",
            alignItems: "center",
            justifyContent: "center",
          }}
        >
          {isVideo ? (
            <VideoCameraOutlined style={{ fontSize: 20, color: "#8b5cf6" }} />
          ) : (
            <FileImageOutlined style={{ fontSize: 20, color: "#3b82f6" }} />
          )}
        </div>
        <div style={{ flex: 1, minWidth: 0 }}>
          <div
            style={{
              fontWeight: 600,
              fontSize: 14,
              color: "var(--text-main)",
              whiteSpace: "nowrap",
              overflow: "hidden",
              textOverflow: "ellipsis",
              marginBottom: 4,
            }}
            title={item.file_name}
          >
            {item.file_name}
          </div>
          <div style={{ fontSize: 12, color: "var(--text-sub)", display: "flex", gap: 12 }}>
            <span>{formatPhotoTime(item.modified_ts)}</span>
            <span>{formatFileSize(item.file_size)}</span>
            {item.width && item.height && (
              <span>{item.width} × {item.height}</span>
            )}
          </div>
        </div>
        <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
          {isVideo && durationLabel && (
            <Tag color="purple" style={{ margin: 0 }}>{durationLabel}</Tag>
          )}
          <Tag color={isVideo ? "purple" : "blue"} style={{ margin: 0 }}>
            {isVideo ? "视频" : "图片"}
          </Tag>
        </div>
      </div>
    );
  };

  const renderGridRow = (row: WallRow, style: React.CSSProperties) => {
    const visualHeight = row.size - gap;

    return (
      <div
        key={row.key}
        className="photo-grid-row"
        style={{
          ...style,
          height: visualHeight,
        }}
      >
        {row.marker && (
          <div className="photo-group-marker" title={row.marker.label}>
            <span className="photo-group-marker-dot" />
            <span>{row.marker.label}</span>
          </div>
        )}
        <div
          className="photo-grid-row-cards"
          style={{
            gridTemplateColumns: `repeat(${columnCount}, minmax(0, 1fr))`,
            columnGap: `${gap}px`,
          }}
        >
          {row.itemIndices.map((itemIndex) => {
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
  };

  if (photos.length === 0) {
    return <div className="photo-empty">暂无媒体文件，先执行一次目录扫描。</div>;
  }

  return (
    <div className="photo-wall" ref={wrapperRef}>
      <div
        className="photo-wall-viewport"
        ref={viewportRef}
        style={viewMode === "list" ? { padding: 0, background: "white" } : undefined}
      >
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

            return viewMode === "list"
              ? renderListRow(rowMeta, {
                  transform: `translateY(${row.start}px)`,
                })
              : renderGridRow(rowMeta, {
                  transform: `translateY(${row.start}px)`,
                });
          })}
        </div>
      </div>

      {showInfiniteHint && (
        <div className="infinite-sentinel">
          {isFetchingNextPage ? "正在加载更多图片..." : "继续下滑加载更多"}
        </div>
      )}

      {timelineMarkers.length > 0 && viewMode === "grid" && (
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
