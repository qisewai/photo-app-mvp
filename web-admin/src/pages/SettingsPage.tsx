import { useQuery } from "@tanstack/react-query";
import {
  Alert,
  Button,
  Card,
  Input,
  InputNumber,
  List,
  Popconfirm,
  Switch,
  Tag,
  Typography,
  message,
  Badge,
} from "antd";
import {
  DeleteOutlined,
  PlusOutlined,
  StopOutlined,
  SyncOutlined,
  FolderOutlined,
  ToolOutlined,
  ClockCircleOutlined,
  CheckCircleOutlined,
  ExclamationCircleOutlined,
  PlayCircleOutlined,
  PauseCircleOutlined,
} from "@ant-design/icons";
import dayjs from "dayjs";
import relativeTime from "dayjs/plugin/relativeTime";
import { useCallback, useEffect, useMemo, useState } from "react";

import {
  addAdminRoot,
  adminScan,
  fetchAdminCurrentLocationJob,
  fetchAdminRoots,
  fetchAdminScanJobs,
  fetchAdminScanSettings,
  fetchHeicTools,
  removeAdminRoot,
  startAdminLocationBackfill,
  stopAdminCurrentLocationJob,
  stopAdminScanJob,
  updateAdminScanSettings,
} from "../api/photoApi";
import { ApiError } from "../api/client";
import { useAdminOutletContext } from "../layouts/adminContext";
import type { GeoTagJobItem, ScanJobItem } from "../types";

dayjs.extend(relativeTime);

const { Text } = Typography;

const SCAN_STATUS_MAP: Record<string, { color: string; label: string; icon: React.ReactNode }> = {
  queued: { color: "default", label: "排队中", icon: <ClockCircleOutlined /> },
  running: { color: "processing", label: "扫描中", icon: <SyncOutlined spin /> },
  success: { color: "success", label: "已完成", icon: <CheckCircleOutlined /> },
  stopped: { color: "warning", label: "已停止", icon: <PauseCircleOutlined /> },
  failed: { color: "error", label: "失败", icon: <ExclamationCircleOutlined /> },
};

function formatDateTime(ts: number | null): string {
  if (!ts) {
    return "-";
  }
  return dayjs.unix(ts).format("YYYY-MM-DD HH:mm:ss");
}

function formatRelativeTime(ts: number | null): string {
  if (!ts) {
    return "-";
  }
  return dayjs.unix(ts).fromNow();
}

function formatDuration(seconds: number): string {
  if (seconds < 60) {
    return `${seconds}秒`;
  }
  if (seconds < 3600) {
    return `${Math.floor(seconds / 60)}分钟`;
  }
  return `${Math.floor(seconds / 3600)}小时${Math.floor((seconds % 3600) / 60)}分钟`;
}

function renderJobMetrics(job: ScanJobItem): string {
  const parts = [];
  if (job.scanned_files > 0) parts.push(`扫描 ${job.scanned_files}`);
  if (job.media_files > 0) parts.push(`媒体 ${job.media_files}`);
  if (job.indexed_files > 0) parts.push(`新增 ${job.indexed_files}`);
  if (job.updated_files > 0) parts.push(`更新 ${job.updated_files}`);
  if (job.removed_files > 0) parts.push(`删除 ${job.removed_files}`);
  if (job.deduped_files > 0) parts.push(`去重 ${job.deduped_files}`);
  return parts.join(" · ") || "准备中...";
}

interface ToolStatusCardProps {
  name: string;
  available: boolean;
  description: string;
}

function ToolStatusCard({ name, available, description }: ToolStatusCardProps) {
  return (
    <div
      style={{
        display: "flex",
        alignItems: "center",
        gap: 16,
        padding: 16,
        borderRadius: 12,
        background: available ? "rgba(34, 197, 94, 0.06)" : "rgba(239, 68, 68, 0.06)",
        border: `1px solid ${available ? "rgba(34, 197, 94, 0.15)" : "rgba(239, 68, 68, 0.15)"}`,
        transition: "all 0.2s",
      }}
    >
      <div
        style={{
          width: 44,
          height: 44,
          borderRadius: 10,
          background: available ? "rgba(34, 197, 94, 0.1)" : "rgba(239, 68, 68, 0.1)",
          display: "flex",
          alignItems: "center",
          justifyContent: "center",
          fontSize: 20,
          color: available ? "#22c55e" : "#ef4444",
        }}
      >
        {available ? <CheckCircleOutlined /> : <ExclamationCircleOutlined />}
      </div>
      <div style={{ flex: 1 }}>
        <div style={{ fontWeight: 600, fontSize: 14, color: "var(--text-main)", marginBottom: 2 }}>
          {name}
        </div>
        <div style={{ fontSize: 12, color: "var(--text-sub)" }}>{description}</div>
      </div>
      <Tag color={available ? "success" : "error"}>{available ? "已就绪" : "未安装"}</Tag>
    </div>
  );
}

export function SettingsPage() {
  const { token, handleApiError } = useAdminOutletContext();
  const [apiMessage, contextHolder] = message.useMessage();

  const [refreshNonce, setRefreshNonce] = useState(0);
  const [newRootPath, setNewRootPath] = useState("");
  const [addingRoot, setAddingRoot] = useState(false);
  const [scanEnabledDraft, setScanEnabledDraft] = useState(false);
  const [scanIntervalDraft, setScanIntervalDraft] = useState(900);
  const [savingScanSettings, setSavingScanSettings] = useState(false);
  const [startingScan, setStartingScan] = useState(false);
  const [stoppingJobId, setStoppingJobId] = useState<string | null>(null);
  const [startingGeoJob, setStartingGeoJob] = useState(false);
  const [stoppingGeoJob, setStoppingGeoJob] = useState(false);

  const rootsQuery = useQuery({
    queryKey: ["adminRoots", token, refreshNonce],
    queryFn: () => fetchAdminRoots(token),
    retry: 1,
  });

  const scanSettingQuery = useQuery({
    queryKey: ["scanSettings", token, refreshNonce],
    queryFn: () => fetchAdminScanSettings(token),
    retry: 1,
  });

  const heicQuery = useQuery({
    queryKey: ["heicTools", token],
    queryFn: () => fetchHeicTools(token),
    retry: 1,
  });

  const scanJobsQuery = useQuery({
    queryKey: ["scanJobs", token],
    queryFn: () => fetchAdminScanJobs(token, 50),
    retry: 1,
    refetchInterval: 1200,
  });

  const locationJobQuery = useQuery({
    queryKey: ["locationTagJob", token],
    queryFn: () => fetchAdminCurrentLocationJob(token),
    retry: false,
    refetchInterval: 1500,
  });

  useEffect(() => {
    const errors = [rootsQuery.error, scanSettingQuery.error, heicQuery.error].filter(Boolean);
    if (errors.length === 0) {
      return;
    }
    handleApiError(errors[0], "加载系统设置失败");
  }, [handleApiError, heicQuery.error, rootsQuery.error, scanSettingQuery.error]);

  useEffect(() => {
    if (!scanJobsQuery.error) {
      return;
    }
    handleApiError(scanJobsQuery.error, "加载扫描任务失败");
  }, [handleApiError, scanJobsQuery.error]);

  useEffect(() => {
    if (!locationJobQuery.error) {
      return;
    }
    if (locationJobQuery.error instanceof ApiError && locationJobQuery.error.status === 404) {
      return;
    }
    handleApiError(locationJobQuery.error, "加载地名标签任务失败");
  }, [handleApiError, locationJobQuery.error]);

  useEffect(() => {
    if (!scanSettingQuery.data) {
      return;
    }
    setScanEnabledDraft(scanSettingQuery.data.enabled);
    setScanIntervalDraft(scanSettingQuery.data.interval_secs);
  }, [scanSettingQuery.data]);

  const nextScanText = useMemo(() => {
    const nextScanAt = scanSettingQuery.data?.next_scan_at ?? 0;
    if (nextScanAt <= 0) {
      return "未计划";
    }
    const relative = dayjs.unix(nextScanAt).fromNow();
    const absolute = dayjs.unix(nextScanAt).format("YYYY-MM-DD HH:mm");
    return `${absolute} (${relative})`;
  }, [scanSettingQuery.data?.next_scan_at]);

  const hasVips = (heicQuery.data?.tools ?? []).includes("vipsthumbnail");
  const hasFfmpeg = (heicQuery.data?.tools ?? []).includes("ffmpeg");
  const hasFfprobe = (heicQuery.data?.tools ?? []).includes("ffprobe");

  const activeScanJob = useMemo(() => {
    return (scanJobsQuery.data ?? []).find((job) => job.status === "queued" || job.status === "running");
  }, [scanJobsQuery.data]);

  const activeLocationJob = useMemo<GeoTagJobItem | null>(() => {
    if (locationJobQuery.error instanceof ApiError && locationJobQuery.error.status === 404) {
      return null;
    }
    return locationJobQuery.data ?? null;
  }, [locationJobQuery.data, locationJobQuery.error]);

  const handleAddRoot = useCallback(async () => {
    const path = newRootPath.trim();
    if (!path) {
      apiMessage.warning("请先输入目录路径");
      return;
    }

    try {
      setAddingRoot(true);
      await addAdminRoot(token, path);
      setNewRootPath("");
      apiMessage.success("目录添加成功");
      setRefreshNonce((value) => value + 1);
    } catch (error) {
      handleApiError(error, "添加目录失败");
    } finally {
      setAddingRoot(false);
    }
  }, [apiMessage, handleApiError, newRootPath, token]);

  const handleDeleteRoot = useCallback(
    async (rootId: number) => {
      try {
        await removeAdminRoot(token, rootId);
        apiMessage.success("目录已移除");
        setRefreshNonce((value) => value + 1);
      } catch (error) {
        handleApiError(error, "移除目录失败");
      }
    },
    [apiMessage, handleApiError, token]
  );

  const handleSaveScanSettings = useCallback(async () => {
    try {
      setSavingScanSettings(true);
      const result = await updateAdminScanSettings(token, {
        enabled: scanEnabledDraft,
        interval_secs: Math.max(60, Math.min(86400, Math.round(scanIntervalDraft))),
      });
      setScanEnabledDraft(result.enabled);
      setScanIntervalDraft(result.interval_secs);
      apiMessage.success("定时扫描设置已保存");
      setRefreshNonce((value) => value + 1);
    } catch (error) {
      handleApiError(error, "保存定时扫描设置失败");
    } finally {
      setSavingScanSettings(false);
    }
  }, [apiMessage, handleApiError, scanEnabledDraft, scanIntervalDraft, token]);

  const handleStartScan = useCallback(async () => {
    try {
      setStartingScan(true);
      await adminScan(token);
      apiMessage.success("扫描任务已创建");
      void scanJobsQuery.refetch();
    } catch (error) {
      handleApiError(error, "创建扫描任务失败");
    } finally {
      setStartingScan(false);
    }
  }, [apiMessage, handleApiError, scanJobsQuery, token]);

  const handleStopScan = useCallback(
    async (jobId: string) => {
      try {
        setStoppingJobId(jobId);
        await stopAdminScanJob(token, jobId);
        apiMessage.success("已发送停止请求");
        void scanJobsQuery.refetch();
      } catch (error) {
        handleApiError(error, "停止扫描任务失败");
      } finally {
        setStoppingJobId(null);
      }
    },
    [apiMessage, handleApiError, scanJobsQuery, token]
  );

  const handleStartLocationJob = useCallback(async () => {
    try {
      setStartingGeoJob(true);
      await startAdminLocationBackfill(token);
      void locationJobQuery.refetch();
    } catch (error) {
      handleApiError(error, "启动地名标签任务失败");
    } finally {
      setStartingGeoJob(false);
    }
  }, [handleApiError, locationJobQuery, token]);

  const handleStopLocationJob = useCallback(async () => {
    try {
      setStoppingGeoJob(true);
      await stopAdminCurrentLocationJob(token);
      void locationJobQuery.refetch();
    } catch (error) {
      handleApiError(error, "停止地名标签任务失败");
    } finally {
      setStoppingGeoJob(false);
    }
  }, [handleApiError, locationJobQuery, token]);

  return (
    <div className="admin-page-grid">
      {contextHolder}

      {/* Directory Management */}
      <Card
        className="page-card"
        bordered={false}
        title={
          <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <FolderOutlined style={{ color: "var(--primary)" }} />
            <span>扫描目录管理</span>
            <Badge count={rootsQuery.data?.length ?? 0} style={{ backgroundColor: "#8b5cf6" }} />
          </div>
        }
      >
        <div
          style={{
            display: "flex",
            gap: 12,
            marginBottom: 20,
            padding: 16,
            background: "rgba(248, 250, 252, 0.8)",
            borderRadius: 12,
            border: "1px dashed rgba(15, 23, 42, 0.1)",
          }}
        >
          <Input
            size="large"
            placeholder="输入新的照片目录绝对路径，例如: /home/photos"
            value={newRootPath}
            onChange={(e) => setNewRootPath(e.target.value)}
            onPressEnter={() => void handleAddRoot()}
            prefix={<FolderOutlined style={{ color: "var(--text-sub)" }} />}
            style={{ flex: 1 }}
          />
          <Button
            type="primary"
            size="large"
            icon={<PlusOutlined />}
            loading={addingRoot}
            onClick={() => void handleAddRoot()}
          >
            添加目录
          </Button>
        </div>

        <List
          className="roots-list"
          loading={rootsQuery.isLoading}
          dataSource={rootsQuery.data ?? []}
          locale={{
            emptyText: (
              <div style={{ textAlign: "center", padding: "40px 20px", color: "var(--text-sub)" }}>
                <FolderOutlined style={{ fontSize: 48, opacity: 0.3, marginBottom: 16 }} />
                <div>暂无扫描目录，请添加一个目录开始索引照片</div>
              </div>
            ),
          }}
          renderItem={(item) => (
            <List.Item
              actions={[
                <Popconfirm
                  key={`delete-${item.id}`}
                  title="确认移除目录？"
                  description="移除后不会再扫描此目录，但已索引的照片不会被删除"
                  onConfirm={() => void handleDeleteRoot(item.id)}
                  okText="移除"
                  cancelText="取消"
                  okButtonProps={{ danger: true }}
                >
                  <Button danger size="small" icon={<DeleteOutlined />}>
                    移除
                  </Button>
                </Popconfirm>,
              ]}
            >
              <div style={{ display: "flex", alignItems: "center", gap: 12 }}>
                <div
                  style={{
                    width: 36,
                    height: 36,
                    borderRadius: 8,
                    background: "rgba(59, 130, 246, 0.1)",
                    display: "flex",
                    alignItems: "center",
                    justifyContent: "center",
                    color: "var(--primary)",
                  }}
                >
                  <FolderOutlined />
                </div>
                <div style={{ flex: 1, minWidth: 0 }}>
                  <Text ellipsis={{ tooltip: item.root_path }} style={{ fontWeight: 500 }}>
                    {item.root_path}
                  </Text>
                  <div style={{ fontSize: 12, color: "var(--text-sub)", marginTop: 2 }}>
                    更新于 {formatRelativeTime(item.updated_at)}
                  </div>
                </div>
              </div>
            </List.Item>
          )}
        />
      </Card>

      {/* Scan Jobs */}
      <Card
        className="page-card"
        bordered={false}
        title={
          <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <SyncOutlined style={{ color: "var(--primary)" }} />
            <span>扫描任务</span>
            {activeScanJob && (
              <Badge
                status="processing"
                text={
                  <Text type="secondary" style={{ fontSize: 13 }}>
                    {activeScanJob.status === "running" ? "正在扫描..." : "排队中..."}
                  </Text>
                }
              />
            )}
          </div>
        }
        extra={
          <Button
            type="primary"
            icon={<PlayCircleOutlined />}
            loading={startingScan || Boolean(activeScanJob)}
            disabled={Boolean(activeScanJob)}
            onClick={() => void handleStartScan()}
          >
            立即扫描
          </Button>
        }
      >
        {activeScanJob ? (
          <Alert
            showIcon
            type="info"
            style={{ marginBottom: 20, borderRadius: 12 }}
            message={
              <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
                <SyncOutlined spin />
                <span>
                  任务 {activeScanJob.job_id.slice(0, 8)}...
                  {activeScanJob.stop_requested ? " 正在停止" : " 正在执行"}
                </span>
              </div>
            }
            description={
              <div style={{ marginTop: 8 }}>
                <div style={{ marginBottom: 8 }}>{renderJobMetrics(activeScanJob)}</div>
                <Text type="secondary" ellipsis={{ tooltip: activeScanJob.current_file ?? "" }}>
                  当前: {activeScanJob.current_file ?? (activeScanJob.stop_requested ? "正在收尾..." : "准备中...")}
                </Text>
                <div style={{ marginTop: 12 }}>
                  <Button
                    danger
                    icon={<StopOutlined />}
                    loading={stoppingJobId === activeScanJob.job_id}
                    disabled={activeScanJob.stop_requested}
                    onClick={() => void handleStopScan(activeScanJob.job_id)}
                    size="small"
                  >
                    停止任务
                  </Button>
                  {activeScanJob.stop_requested && (
                    <Tag color="warning" style={{ marginLeft: 8 }}>
                      已请求停止
                    </Tag>
                  )}
                </div>
              </div>
            }
          />
        ) : (
          <div
            style={{
              padding: 24,
              textAlign: "center",
              background: "rgba(248, 250, 252, 0.8)",
              borderRadius: 12,
              color: "var(--text-sub)",
              marginBottom: 20,
            }}
          >
            <CheckCircleOutlined style={{ fontSize: 32, color: "#22c55e", marginBottom: 12 }} />
            <div>当前没有运行中的扫描任务</div>
          </div>
        )}

        <List
          className="scan-jobs-list"
          loading={scanJobsQuery.isLoading}
          dataSource={scanJobsQuery.data?.slice(0, 10) ?? []}
          locale={{ emptyText: "暂无扫描任务记录" }}
          renderItem={(item) => {
            const status = SCAN_STATUS_MAP[item.status] ?? {
              color: "default",
              label: item.status,
              icon: null,
            };
            const duration =
              item.started_at && item.finished_at ? item.finished_at - item.started_at : null;

            return (
              <List.Item>
                <div style={{ width: "100%" }}>
                  <div style={{ display: "flex", alignItems: "center", gap: 12, marginBottom: 8 }}>
                    <Tag color={status.color} icon={status.icon}>
                      {status.label}
                    </Tag>
                    <Text code style={{ fontSize: 12 }}>
                      {item.job_id.slice(0, 8)}
                    </Text>
                    <Tag color={item.trigger === "manual" ? "blue" : "purple"}>
                      {item.trigger === "manual" ? "手动" : "定时"}
                    </Tag>
                    {item.stop_requested && <Tag color="warning">已停止</Tag>}
                    <Text type="secondary" style={{ marginLeft: "auto", fontSize: 12 }}>
                      {formatRelativeTime(item.queued_at)}
                    </Text>
                  </div>

                  <div style={{ fontSize: 13, color: "var(--text-sub)", marginBottom: 4 }}>
                    {renderJobMetrics(item)}
                  </div>

                  <div style={{ fontSize: 12, color: "var(--text-sub)", opacity: 0.8 }}>
                    {item.started_at ? (
                      <>
                        开始: {formatDateTime(item.started_at)}
                        {duration !== null && ` · 耗时 ${formatDuration(duration)}`}
                      </>
                    ) : (
                      "等待开始..."
                    )}
                  </div>

                  {item.error_message && (
                    <Alert
                      type="error"
                      showIcon
                      message={item.error_message}
                      style={{ marginTop: 8, fontSize: 12 }}
                    />
                  )}
                </div>
              </List.Item>
            );
          }}
        />
      </Card>

      {/* Location Tag Jobs */}
      <Card
        className="page-card"
        bordered={false}
        title={
          <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <ToolOutlined style={{ color: "var(--primary)" }} />
            <span>地名标签回填</span>
          </div>
        }
        extra={
          activeLocationJob ? (
            <Button
              danger
              icon={<StopOutlined />}
              loading={stoppingGeoJob}
              onClick={() => void handleStopLocationJob()}
            >
              停止任务
            </Button>
          ) : (
            <Button
              type="primary"
              icon={<PlayCircleOutlined />}
              loading={startingGeoJob}
              onClick={() => void handleStartLocationJob()}
            >
              启动回填
            </Button>
          )
        }
      >
        {activeLocationJob ? (
          <div
            style={{
              padding: 16,
              borderRadius: 12,
              background: "rgba(248, 250, 252, 0.8)",
              border: "1px solid rgba(15, 23, 42, 0.08)",
            }}
          >
            <div style={{ marginBottom: 10, fontWeight: 500 }}>
              状态: {activeLocationJob.status === "running" ? "执行中" : "排队中"}
            </div>
            <div style={{ fontSize: 13, color: "var(--text-sub)" }}>
              已处理 {activeLocationJob.processed} / {activeLocationJob.total} · 成功 {activeLocationJob.success} · 失败{" "}
              {activeLocationJob.failed}
            </div>
            <div style={{ marginTop: 8, fontSize: 12, color: "var(--text-sub)" }}>
              当前照片 ID: {activeLocationJob.current_photo_id ?? "-"}
            </div>
          </div>
        ) : (
          <div
            style={{
              padding: 16,
              borderRadius: 12,
              background: "rgba(248, 250, 252, 0.8)",
              color: "var(--text-sub)",
              textAlign: "center",
            }}
          >
            当前没有运行中的地名标签任务
          </div>
        )}
      </Card>

      {/* Auto Scan Settings */}
      <Card
        className="page-card"
        bordered={false}
        title={
          <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <ClockCircleOutlined style={{ color: "var(--primary)" }} />
            <span>定时扫描</span>
          </div>
        }
      >
        <div
          style={{
            display: "flex",
            alignItems: "center",
            gap: 24,
            flexWrap: "wrap",
            padding: 16,
            background: "rgba(248, 250, 252, 0.8)",
            borderRadius: 12,
          }}
        >
          <div style={{ display: "flex", alignItems: "center", gap: 12 }}>
            <Switch
              checked={scanEnabledDraft}
              onChange={setScanEnabledDraft}
              checkedChildren="开启"
              unCheckedChildren="关闭"
            />
            <span style={{ fontWeight: 500 }}>启用定时扫描</span>
          </div>

          <div style={{ display: "flex", alignItems: "center", gap: 12 }}>
            <span style={{ color: "var(--text-sub)" }}>扫描间隔</span>
            <InputNumber
              min={60}
              max={86400}
              step={300}
              value={scanIntervalDraft}
              onChange={(value) => setScanIntervalDraft(Number(value) || 60)}
              disabled={!scanEnabledDraft}
              addonAfter="秒"
              style={{ width: 150 }}
            />
            <Text type="secondary" style={{ fontSize: 12 }}>
              ({formatDuration(scanIntervalDraft)})
            </Text>
          </div>

          <Button
            type="primary"
            loading={savingScanSettings}
            onClick={() => void handleSaveScanSettings()}
            disabled={!scanEnabledDraft && scanEnabledDraft === scanSettingQuery.data?.enabled}
          >
            保存设置
          </Button>
        </div>

        {scanEnabledDraft && (
          <div style={{ marginTop: 16, padding: 12, background: "#eff6ff", borderRadius: 8 }}>
            <Text type="secondary" style={{ fontSize: 13 }}>
              <ClockCircleOutlined style={{ marginRight: 8 }} />
              下次扫描时间: <Text strong>{nextScanText}</Text>
            </Text>
          </div>
        )}
      </Card>

      {/* Tool Environment */}
      <Card
        className="page-card"
        bordered={false}
        title={
          <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <ToolOutlined style={{ color: "var(--primary)" }} />
            <span>工具环境检测</span>
          </div>
        }
      >
        {heicQuery.data ? (
          <div style={{ display: "grid", gap: 12 }}>
            <ToolStatusCard
              name="vipsthumbnail"
              available={hasVips}
              description={hasVips ? "图片缩略图生成能力正常" : "未检测到，图片缩略图功能不可用"}
            />
            <ToolStatusCard
              name="ffmpeg"
              available={hasFfmpeg}
              description={hasFfmpeg ? "视频预览封面生成能力正常" : "未检测到，视频封面功能不可用"}
            />
            <ToolStatusCard
              name="ffprobe"
              available={hasFfprobe}
              description={hasFfprobe ? "视频元信息提取能力正常" : "未检测到，视频信息功能不可用"}
            />

            {heicQuery.data.tools.length > 0 && (
              <div style={{ marginTop: 8, padding: 12, background: "rgba(248, 250, 252, 0.8)", borderRadius: 8 }}>
                <Text type="secondary" style={{ fontSize: 12 }}>
                  已检测工具: {heicQuery.data.tools.join(", ")}
                </Text>
              </div>
            )}
          </div>
        ) : (
          <div style={{ textAlign: "center", padding: 40, color: "var(--text-sub)" }}>
            <SyncOutlined spin style={{ fontSize: 24, marginBottom: 12 }} />
            <div>正在检测工具环境...</div>
          </div>
        )}
      </Card>
    </div>
  );
}
