import { useInfiniteQuery } from "@tanstack/react-query";
import { Card, Select, Skeleton, Spin } from "antd";
import { useCallback, useEffect, useMemo, useState } from "react";

import { fetchAdminPhotos } from "../api/photoApi";
import { PhotoViewer } from "../components/PhotoViewer";
import { PhotoWall } from "../components/PhotoWall";
import { useAdminOutletContext } from "../layouts/adminContext";
import type { PhotoGroupMode } from "../types";

const PAGE_SIZE = 80;
const GROUP_MODE_KEY = "photo_group_mode";
const CATEGORY_FILTER_KEY = "media_category_filter";

interface ViewerState {
  open: boolean; // 是否显示浏览弹层
  index: number; // 当前浏览的图片索引
}

type MediaCategoryFilter = "all" | "image" | "video";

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

export function GalleryPage() {
  const { token, handleApiError } = useAdminOutletContext();

  const [groupMode, setGroupMode] = useState<PhotoGroupMode>(readInitialGroupMode);
  // 图库媒体类别筛选：all / image / video
  const [categoryFilter, setCategoryFilter] = useState<MediaCategoryFilter>(readInitialCategoryFilter);
  const [viewer, setViewer] = useState<ViewerState>({ open: false, index: 0 });

  const photosQuery = useInfiniteQuery({
    queryKey: ["adminPhotos", token, categoryFilter],
    enabled: Boolean(token),
    initialPageParam: 1,
    queryFn: ({ pageParam }) =>
      fetchAdminPhotos(
        token,
        Number(pageParam),
        PAGE_SIZE,
        categoryFilter === "all" ? undefined : categoryFilter
      ),
    getNextPageParam: (lastPage, allPages) => {
      if (lastPage.items.length < PAGE_SIZE) {
        return undefined;
      }
      return allPages.length + 1;
    },
    retry: 1,
  });

  useEffect(() => {
    if (!photosQuery.error) {
      return;
    }
    handleApiError(photosQuery.error, "加载图库失败");
  }, [handleApiError, photosQuery.error]);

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
    // 兼容历史数据中的大小写差异，统一按小写比较媒体类型。
    return photos.filter((item) => (item.media_type ?? "").toLowerCase() === categoryFilter);
  }, [categoryFilter, photos]);

  const backendAlreadyFilteredByCategory = useMemo(() => {
    if (categoryFilter === "all") {
      return true;
    }
    if (photos.length === 0) {
      return true;
    }
    // 若当前已加载数据全部匹配类别，视为后端已生效筛选。
    return photos.every((item) => (item.media_type ?? "").toLowerCase() === categoryFilter);
  }, [categoryFilter, photos]);

  useEffect(() => {
    // 兼容旧后端（不支持 media_type）：
    // 当后端返回混合媒体且当前类别为空时，自动补页直到命中该类别或翻完。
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

  const currentPhoto = filteredPhotos[viewer.index];

  return (
    <div className="admin-page-grid">
      <Card bordered={false} className="page-card gallery-card">
        <div className="gallery-toolbar-compact">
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
          />
          <span className="label">类别</span>
          <Select
            className="gallery-group-select"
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
        </div>
        <Spin spinning={photosQuery.isLoading} tip="正在加载媒体...">
          {photosQuery.isLoading ? (
            <div className="wall-skeleton">
              {Array.from({ length: 10 }).map((_, idx) => (
                <Skeleton.Image active key={idx} className="wall-skeleton-item" />
              ))}
            </div>
          ) : (
            <PhotoWall
              key={`${categoryFilter}-${groupMode}`}
              photos={filteredPhotos}
              groupMode={groupMode}
              buildPreviewUrl={buildPreviewUrl}
              buildRawUrl={buildRawUrl}
              onOpenPhoto={handleOpenPhoto}
              hasNextPage={Boolean(photosQuery.hasNextPage)}
              isFetchingNextPage={photosQuery.isFetchingNextPage}
              onLoadMore={handleLoadMore}
            />
          )}
        </Spin>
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
      />

      {viewer.open && currentPhoto && (
        <div className="viewer-footer-hint">当前浏览：{currentPhoto.file_name}</div>
      )}
    </div>
  );
}
