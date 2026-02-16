import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import {
  Alert,
  Button,
  Card,
  Input,
  Layout,
  Segmented,
  Skeleton,
  Space,
  Spin,
  Tag,
  Typography,
  message,
} from "antd";
import { LogoutOutlined, ReloadOutlined, SearchOutlined, SyncOutlined } from "@ant-design/icons";
import { useCallback, useEffect, useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";

import { AuthExpiredError } from "../api/client";
import { adminMe, adminScan, fetchAdminPhotos, fetchHeicTools } from "../api/photoApi";
import { PhotoViewer } from "../components/PhotoViewer";
import { PhotoWall } from "../components/PhotoWall";
import { useInfiniteScroll } from "../hooks/useInfiniteScroll";
import type { PhotoGroupMode } from "../types";
import { buildPhotoGroups } from "../utils/grouping";

const TOKEN_KEY = "photo_admin_token";
const TOKEN_EXPIRE_KEY = "photo_admin_token_expires_at";
const GROUP_MODE_KEY = "photo_group_mode";
const PAGE_SIZE = 80;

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
  const navigate = useNavigate();
  const [apiMessage, contextHolder] = message.useMessage();
  const [scanPath, setScanPath] = useState("");
  const [refreshNonce, setRefreshNonce] = useState(0);
  const [groupMode, setGroupMode] = useState<PhotoGroupMode>(readInitialGroupMode);
  const [viewer, setViewer] = useState<ViewerState>({ open: false, index: 0 });
  const [scanning, setScanning] = useState(false);
  const [token, setToken] = useState(() => localStorage.getItem(TOKEN_KEY));

  const doLogout = useCallback(() => {
    localStorage.removeItem(TOKEN_KEY);
    localStorage.removeItem(TOKEN_EXPIRE_KEY);
    setToken(null);
    navigate("/admin/login", { replace: true });
  }, [navigate]);

  useEffect(() => {
    if (!token) {
      navigate("/admin/login", { replace: true });
    }
  }, [navigate, token]);

  const meQuery = useQuery({
    queryKey: ["adminMe", token],
    enabled: Boolean(token),
    queryFn: () => adminMe(token!),
    retry: false,
  });

  const heicQuery = useQuery({
    queryKey: ["heicTools", token],
    enabled: Boolean(token),
    queryFn: () => fetchHeicTools(token!),
    retry: false,
  });

  const photosQuery = useInfiniteQuery({
    queryKey: ["adminPhotos", token, refreshNonce],
    enabled: Boolean(token),
    initialPageParam: 1,
    queryFn: ({ pageParam }) => fetchAdminPhotos(token!, Number(pageParam), PAGE_SIZE),
    getNextPageParam: (lastPage, allPages) => {
      if (lastPage.items.length < PAGE_SIZE) {
        return undefined;
      }
      return allPages.length + 1;
    },
    retry: 1,
  });

  useEffect(() => {
    const errors = [meQuery.error, heicQuery.error, photosQuery.error].filter(Boolean);
    if (errors.length === 0) {
      return;
    }

    const firstError = errors[0];
    if (firstError instanceof AuthExpiredError) {
      apiMessage.warning("登录已过期，请重新登录");
      doLogout();
      return;
    }

    if (firstError instanceof Error) {
      apiMessage.error(firstError.message);
    }
  }, [apiMessage, doLogout, heicQuery.error, meQuery.error, photosQuery.error]);

  const photos = useMemo(() => {
    if (!photosQuery.data) {
      return [];
    }
    return photosQuery.data.pages.flatMap((page) => page.items);
  }, [photosQuery.data]);

  const groups = useMemo(() => buildPhotoGroups(photos, groupMode), [groupMode, photos]);

  const indexMap = useMemo(() => {
    const map = new Map<number, number>();
    photos.forEach((photo, index) => {
      map.set(photo.id, index);
    });
    return map;
  }, [photos]);

  const buildPreviewUrl = useCallback(
    (path: string) => {
      const params = new URLSearchParams({ path, token: token ?? "" });
      return `/api/v1/admin/preview?${params.toString()}`;
    },
    [token]
  );

  const buildRawUrl = useCallback(
    (path: string) => {
      const params = new URLSearchParams({ path, token: token ?? "" });
      return `/api/v1/admin/raw?${params.toString()}`;
    },
    [token]
  );

  const sentinelRef = useInfiniteScroll({
    enabled:
      Boolean(token) &&
      Boolean(photosQuery.hasNextPage) &&
      !photosQuery.isFetchingNextPage &&
      !photosQuery.isLoading,
    onLoadMore: () => {
      void photosQuery.fetchNextPage();
    },
  });

  const handleScan = useCallback(async () => {
    if (!token) {
      return;
    }

    try {
      setScanning(true);
      const result = await adminScan(token, scanPath);
      apiMessage.success(`扫描完成：文件 ${result.scanned_files}，图片 ${result.image_files}`);
      setRefreshNonce((v) => v + 1);
    } catch (error) {
      const messageText = error instanceof Error ? error.message : "扫描失败";
      apiMessage.error(messageText);
    } finally {
      setScanning(false);
    }
  }, [apiMessage, scanPath, token]);

  const currentPhoto = photos[viewer.index];

  if (!token) {
    return null;
  }

  return (
    <Layout className="gallery-layout">
      {contextHolder}
      <Layout.Header className="gallery-header">
        <div className="gallery-header-left">
          <Typography.Title level={4}>照片管理后台</Typography.Title>
          {meQuery.data && <Tag color="blue">当前用户：{meQuery.data.username}</Tag>}
        </div>
        <Space>
          <Button icon={<ReloadOutlined />} onClick={() => setRefreshNonce((v) => v + 1)}>
            刷新
          </Button>
          <Button icon={<LogoutOutlined />} onClick={doLogout}>
            退出登录
          </Button>
        </Space>
      </Layout.Header>

      <Layout.Content className="gallery-content">
        <Card className="control-card" bordered={false}>
          <div className="control-row">
            <Input
              size="large"
              prefix={<SearchOutlined />}
              placeholder="可选：输入扫描目录；留空时使用后端默认目录"
              value={scanPath}
              onChange={(event) => setScanPath(event.target.value)}
            />
            <Button
              type="primary"
              size="large"
              loading={scanning}
              icon={<SyncOutlined />}
              onClick={() => void handleScan()}
            >
              扫描目录
            </Button>
          </div>

          <div className="control-row second">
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
          </div>

          {heicQuery.data && (
            <Alert
              showIcon
              type={heicQuery.data.available ? "success" : "warning"}
              message={
                heicQuery.data.available
                  ? `HEIC 转码工具可用：${heicQuery.data.tools.join(", ")}`
                  : "HEIC 转码工具未安装（magick/convert/ffmpeg/heif-convert/vipsthumbnail）"
              }
            />
          )}
        </Card>

        <Card bordered={false} className="wall-card">
          <Spin spinning={photosQuery.isLoading || meQuery.isLoading} tip="正在加载图片...">
            {photosQuery.isLoading ? (
              <div className="wall-skeleton">
                {Array.from({ length: 10 }).map((_, idx) => (
                  <Skeleton.Image active key={idx} className="wall-skeleton-item" />
                ))}
              </div>
            ) : (
              <PhotoWall
                photos={photos}
                groups={groups}
                groupMode={groupMode}
                indexMap={indexMap}
                buildPreviewUrl={buildPreviewUrl}
                buildRawUrl={buildRawUrl}
                onOpenPhoto={(index) => setViewer({ open: true, index })}
              />
            )}
          </Spin>

          <div ref={sentinelRef} className="infinite-sentinel">
            {photosQuery.isFetchingNextPage
              ? "正在加载更多图片..."
              : photosQuery.hasNextPage
                ? "下滑自动加载更多"
                : "已加载全部图片"}
          </div>
        </Card>
      </Layout.Content>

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
    </Layout>
  );
}
