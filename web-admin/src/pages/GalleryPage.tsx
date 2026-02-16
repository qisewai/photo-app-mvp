import { useInfiniteQuery } from "@tanstack/react-query";
import { Button, Card, Segmented, Skeleton, Spin, Space } from "antd";
import { ReloadOutlined } from "@ant-design/icons";
import { useCallback, useEffect, useMemo, useState } from "react";

import { fetchAdminPhotos } from "../api/photoApi";
import { PhotoViewer } from "../components/PhotoViewer";
import { PhotoWall } from "../components/PhotoWall";
import { useAdminOutletContext } from "../layouts/adminContext";
import type { PhotoGroupMode } from "../types";

const PAGE_SIZE = 80;
const GROUP_MODE_KEY = "photo_group_mode";

interface ViewerState {
  open: boolean; // 是否显示浏览弹层
  index: number; // 当前浏览的图片索引
}

function readInitialGroupMode(): PhotoGroupMode {
  const saved = localStorage.getItem(GROUP_MODE_KEY);
  if (saved === "day" || saved === "week" || saved === "month" || saved === "year") {
    return saved;
  }
  return "none";
}

export function GalleryPage() {
  const { token, handleApiError } = useAdminOutletContext();

  const [groupMode, setGroupMode] = useState<PhotoGroupMode>(readInitialGroupMode);
  const [viewer, setViewer] = useState<ViewerState>({ open: false, index: 0 });
  const [refreshNonce, setRefreshNonce] = useState(0);

  const photosQuery = useInfiniteQuery({
    queryKey: ["adminPhotos", token, refreshNonce],
    enabled: Boolean(token),
    initialPageParam: 1,
    queryFn: ({ pageParam }) => fetchAdminPhotos(token, Number(pageParam), PAGE_SIZE),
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

  const currentPhoto = photos[viewer.index];

  return (
    <div className="admin-page-grid">
      <Card className="page-card" bordered={false}>
        <div className="page-row">
          <Space size="middle" wrap>
            <span className="label">分组方式</span>
            <Segmented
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
          </Space>
          <Button icon={<ReloadOutlined />} onClick={() => setRefreshNonce((v) => v + 1)}>
            刷新图库
          </Button>
        </div>
      </Card>

      <Card bordered={false} className="page-card">
        <Spin spinning={photosQuery.isLoading} tip="正在加载图片...">
          {photosQuery.isLoading ? (
            <div className="wall-skeleton">
              {Array.from({ length: 10 }).map((_, idx) => (
                <Skeleton.Image active key={idx} className="wall-skeleton-item" />
              ))}
            </div>
          ) : (
            <PhotoWall
              photos={photos}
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
        photos={photos}
        buildPreviewUrl={buildPreviewUrl}
        buildRawUrl={buildRawUrl}
        onClose={() => setViewer((prev) => ({ ...prev, open: false }))}
        onChangeIndex={(next) => {
          const clamped = Math.max(0, Math.min(photos.length - 1, next));
          setViewer((prev) => ({ ...prev, index: clamped }));
        }}
      />

      {viewer.open && currentPhoto && (
        <div className="viewer-footer-hint">当前浏览：{currentPhoto.file_name}</div>
      )}
    </div>
  );
}
