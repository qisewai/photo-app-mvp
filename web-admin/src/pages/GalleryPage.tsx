import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { Card, Select, Skeleton, Badge, Tooltip, Button } from "antd";
import {
  PictureOutlined,
  VideoCameraOutlined,
  AppstoreOutlined,
  UnorderedListOutlined,
  CalendarOutlined,
  FilterOutlined,
} from "@ant-design/icons";
import { useCallback, useEffect, useMemo, useState } from "react";

import { fetchAdminPhotos, fetchAdminTags, updateAdminPhotoManualTags } from "../api/photoApi";
import { PhotoViewer } from "../components/PhotoViewer";
import { PhotoWall } from "../components/PhotoWall";
import { useAdminOutletContext } from "../layouts/adminContext";
import type { PhotoGroupMode } from "../types";

const PAGE_SIZE = 80;
const GROUP_MODE_KEY = "photo_group_mode";
const CATEGORY_FILTER_KEY = "media_category_filter";
const TAG_FILTER_KEY = "media_tag_filter";
const TAG_MATCH_KEY = "media_tag_match";

interface ViewerState {
  open: boolean;
  index: number;
}

type MediaCategoryFilter = "all" | "image" | "video";
type ViewMode = "grid" | "list";

function readInitialGroupMode(): PhotoGroupMode {
  const saved = localStorage.getItem(GROUP_MODE_KEY);
  if (saved === "day" || saved === "week" || saved === "month" || saved === "year") {
    return saved;
  }
  return "none";
}

function readInitialCategoryFilter(): MediaCategoryFilter {
  const saved = localStorage.getItem(CATEGORY_FILTER_KEY);
  if (saved === "image" || saved === "video") {
    return saved;
  }
  return "all";
}

function formatNumber(num: number): string {
  if (num >= 10000) {
    return `${(num / 10000).toFixed(1)}万`;
  }
  if (num >= 1000) {
    return `${(num / 1000).toFixed(1)}K`;
  }
  return String(num);
}

function readInitialTagFilter(): string[] {
  const saved = localStorage.getItem(TAG_FILTER_KEY);
  if (!saved) {
    return [];
  }
  try {
    const parsed = JSON.parse(saved);
    if (Array.isArray(parsed)) {
      return parsed.map((item) => String(item)).filter((item) => item.trim().length > 0);
    }
  } catch {
    return [];
  }
  return [];
}

function readInitialTagMatch(): "all" | "any" {
  const saved = localStorage.getItem(TAG_MATCH_KEY);
  if (saved === "any") {
    return "any";
  }
  return "all";
}

export function GalleryPage() {
  const { token, handleApiError } = useAdminOutletContext();

  const [groupMode, setGroupMode] = useState<PhotoGroupMode>(readInitialGroupMode);
  const [categoryFilter, setCategoryFilter] = useState<MediaCategoryFilter>(readInitialCategoryFilter);
  const [tagFilter, setTagFilter] = useState<string[]>(readInitialTagFilter);
  const [tagMatch, setTagMatch] = useState<"all" | "any">(readInitialTagMatch);
  const [viewMode, setViewMode] = useState<ViewMode>("grid");
  const [viewer, setViewer] = useState<ViewerState>({ open: false, index: 0 });

  const photosQuery = useInfiniteQuery({
    queryKey: ["adminPhotos", token, categoryFilter, tagFilter, tagMatch],
    enabled: Boolean(token),
    initialPageParam: 1,
    queryFn: ({ pageParam }) =>
      fetchAdminPhotos(
        token,
        Number(pageParam),
        PAGE_SIZE,
        categoryFilter === "all" ? undefined : categoryFilter,
        {
          tags: tagFilter,
          tagMatch,
        }
      ),
    getNextPageParam: (lastPage, allPages) => {
      if (lastPage.items.length < PAGE_SIZE) {
        return undefined;
      }
      return allPages.length + 1;
    },
    retry: 1,
  });

  const tagOptionsQuery = useQuery({
    queryKey: ["adminTags", token],
    enabled: Boolean(token),
    queryFn: () => fetchAdminTags(token, { limit: 200 }),
    retry: 1,
  });

  useEffect(() => {
    if (!photosQuery.error) {
      return;
    }
    handleApiError(photosQuery.error, "加载图库失败");
  }, [handleApiError, photosQuery.error]);

  useEffect(() => {
    if (!tagOptionsQuery.error) {
      return;
    }
    handleApiError(tagOptionsQuery.error, "加载标签失败");
  }, [handleApiError, tagOptionsQuery.error]);

  const photos = useMemo(() => {
    if (!photosQuery.data) {
      return [];
    }
    return photosQuery.data.pages.flatMap((page) => page.items);
  }, [photosQuery.data]);

  const filteredPhotos = useMemo(() => {
    if (categoryFilter === "all") {
      return photos;
    }
    return photos.filter((item) => (item.media_type ?? "").toLowerCase() === categoryFilter);
  }, [categoryFilter, photos]);

  const stats = useMemo(() => {
    const total = filteredPhotos.length;
    const images = filteredPhotos.filter((p) => p.media_type === "image").length;
    const videos = filteredPhotos.filter((p) => p.media_type === "video").length;
    return { total, images, videos };
  }, [filteredPhotos]);

  const backendAlreadyFilteredByCategory = useMemo(() => {
    if (categoryFilter === "all") {
      return true;
    }
    if (photos.length === 0) {
      return true;
    }
    return photos.every((item) => (item.media_type ?? "").toLowerCase() === categoryFilter);
  }, [categoryFilter, photos]);

  const tagOptions = useMemo(() => {
    return (tagOptionsQuery.data ?? []).map((item) => ({
      label: item.source === "location" ? `${item.name} (地名)` : item.name,
      value: item.name,
    }));
  }, [tagOptionsQuery.data]);

  useEffect(() => {
    if (categoryFilter === "all") {
      return;
    }
    if (backendAlreadyFilteredByCategory) {
      return;
    }
    if (photosQuery.isLoading || photosQuery.isFetchingNextPage) {
      return;
    }
    if (!photosQuery.hasNextPage) {
      return;
    }
    if (filteredPhotos.length > 0) {
      return;
    }
    void photosQuery.fetchNextPage();
  }, [
    backendAlreadyFilteredByCategory,
    categoryFilter,
    filteredPhotos.length,
    photosQuery.fetchNextPage,
    photosQuery.hasNextPage,
    photosQuery.isFetchingNextPage,
    photosQuery.isLoading,
  ]);

  const buildPreviewUrl = useCallback(
    (path: string, size: "thumb" | "viewer" = "viewer") => {
      const params = new URLSearchParams({ path, token, size });
      return `/api/v1/admin/preview?${params.toString()}`;
    },
    [token]
  );

  const buildRawUrl = useCallback(
    (path: string) => {
      const params = new URLSearchParams({ path, token });
      return `/api/v1/admin/raw?${params.toString()}`;
    },
    [token]
  );

  const handleLoadMore = useCallback(() => {
    if (!photosQuery.hasNextPage || photosQuery.isFetchingNextPage || photosQuery.isLoading) {
      return;
    }
    void photosQuery.fetchNextPage();
  }, [
    photosQuery.fetchNextPage,
    photosQuery.hasNextPage,
    photosQuery.isFetchingNextPage,
    photosQuery.isLoading,
  ]);

  const handleOpenPhoto = useCallback((index: number) => {
    setViewer({ open: true, index });
  }, []);

  const handleSaveManualTags = useCallback(
    async (photoId: number, tags: string[]) => {
      await updateAdminPhotoManualTags(token, photoId, tags);
      await photosQuery.refetch();
      void tagOptionsQuery.refetch();
    },
    [photosQuery, tagOptionsQuery, token]
  );

  const currentPhoto = filteredPhotos[viewer.index];

  const renderEmpty = () => (
    <div className="gallery-empty">
      <div className="gallery-empty-icon">
        {categoryFilter === "video" ? <VideoCameraOutlined /> : <PictureOutlined />}
      </div>
      <div className="gallery-empty-title">
        {photosQuery.isLoading ? "正在加载媒体文件..." : "暂无媒体文件"}
      </div>
      <div className="gallery-empty-desc">
        {photosQuery.isLoading
          ? "请稍候，正在从服务器获取照片数据"
          : tagFilter.length > 0
          ? `当前标签筛选（${tagMatch === "all" ? "全部匹配" : "任一匹配"}）下没有结果`
          : categoryFilter === "all"
          ? "请先执行一次目录扫描以索引照片"
          : `当前筛选条件下没有${categoryFilter === "video" ? "视频" : "图片"}文件`}
      </div>
    </div>
  );

  return (
    <div className="admin-page-grid">
      <Card bordered={false} className="page-card gallery-card">
        <div className="gallery-toolbar">
          <div className="gallery-toolbar-left">
            <FilterOutlined style={{ color: "var(--text-sub)" }} />
            <span className="label">分组</span>
            <Select
              className="gallery-group-select"
              value={groupMode}
              options={[
                { label: "不分组", value: "none" },
                { label: "按天", value: "day" },
                { label: "按周", value: "week" },
                { label: "按月", value: "month" },
                { label: "按年", value: "year" },
              ]}
              onChange={(value) => {
                const next = value as PhotoGroupMode;
                setGroupMode(next);
                localStorage.setItem(GROUP_MODE_KEY, next);
              }}
              suffixIcon={<CalendarOutlined />}
            />
            <span className="label">类别</span>
            <Select
              className="gallery-filter-select"
              value={categoryFilter}
              options={[
                { label: "全部", value: "all" },
                { label: "图片", value: "image" },
                { label: "视频", value: "video" },
              ]}
              onChange={(value) => {
                const next = value as MediaCategoryFilter;
                setCategoryFilter(next);
                localStorage.setItem(CATEGORY_FILTER_KEY, next);
                setViewer((prev) => ({ ...prev, index: 0 }));
              }}
            />
            <span className="label">标签</span>
            <Select
              mode="tags"
              value={tagFilter}
              options={tagOptions}
              placeholder="按标签筛选"
              style={{ minWidth: 220 }}
              onChange={(values) => {
                const next = values.map((item) => String(item)).filter((item) => item.trim().length > 0);
                setTagFilter(next);
                localStorage.setItem(TAG_FILTER_KEY, JSON.stringify(next));
                setViewer((prev) => ({ ...prev, index: 0 }));
              }}
            />
            <Select
              value={tagMatch}
              style={{ width: 108 }}
              options={[
                { label: "全部匹配", value: "all" },
                { label: "任一匹配", value: "any" },
              ]}
              onChange={(value) => {
                const next = value as "all" | "any";
                setTagMatch(next);
                localStorage.setItem(TAG_MATCH_KEY, next);
              }}
            />
          </div>
          
          <div className="gallery-toolbar-right">
            <div className="gallery-stats">
              <Badge count={stats.images} style={{ backgroundColor: "#3b82f6" }} />
              <span>图片</span>
              <span style={{ opacity: 0.3 }}>|</span>
              <Badge count={stats.videos} style={{ backgroundColor: "#8b5cf6" }} />
              <span>视频</span>
              <span style={{ opacity: 0.3 }}>|</span>
              <span>共 {formatNumber(stats.total)}</span>
            </div>
            
            <Tooltip title="网格视图">
              <Button
                type={viewMode === "grid" ? "primary" : "default"}
                icon={<AppstoreOutlined />}
                onClick={() => setViewMode("grid")}
              />
            </Tooltip>
            <Tooltip title="列表视图">
              <Button
                type={viewMode === "list" ? "primary" : "default"}
                icon={<UnorderedListOutlined />}
                onClick={() => setViewMode("list")}
              />
            </Tooltip>
          </div>
        </div>

        {photosQuery.isLoading && photos.length === 0 ? (
          <div className="wall-skeleton">
            {Array.from({ length: 12 }).map((_, idx) => (
              <Skeleton.Image active key={idx} className="wall-skeleton-item" />
            ))}
          </div>
        ) : filteredPhotos.length === 0 ? (
          renderEmpty()
        ) : (
          <PhotoWall
            key={`${categoryFilter}-${groupMode}-${viewMode}`}
            photos={filteredPhotos}
            groupMode={groupMode}
            viewMode={viewMode}
            buildPreviewUrl={buildPreviewUrl}
            buildRawUrl={buildRawUrl}
            onOpenPhoto={handleOpenPhoto}
            hasNextPage={Boolean(photosQuery.hasNextPage)}
            isFetchingNextPage={photosQuery.isFetchingNextPage}
            onLoadMore={handleLoadMore}
          />
        )}
      </Card>

      <PhotoViewer
        open={viewer.open}
        index={viewer.index}
        photos={filteredPhotos}
        buildPreviewUrl={buildPreviewUrl}
        buildRawUrl={buildRawUrl}
        onClose={() => setViewer((prev) => ({ ...prev, open: false }))}
        onChangeIndex={(next) => {
          const clamped = Math.max(0, Math.min(filteredPhotos.length - 1, next));
          setViewer((prev) => ({ ...prev, index: clamped }));
        }}
        tagSuggestions={(tagOptionsQuery.data ?? [])
          .filter((item) => item.source === "manual")
          .map((item) => item.name)}
        onUpdateManualTags={async (photoId, tags) => {
          try {
            await handleSaveManualTags(photoId, tags);
          } catch (error) {
            handleApiError(error, "保存手动标签失败");
            throw error;
          }
        }}
      />

      {viewer.open && currentPhoto && (
        <div className="viewer-footer-hint">
          当前浏览：{currentPhoto.file_name} ({viewer.index + 1} / {filteredPhotos.length})
        </div>
      )}
    </div>
  );
}
