import { useQuery } from "@tanstack/react-query";
import {
  Alert,
  Button,
  Card,
  Divider,
  Input,
  InputNumber,
  List,
  Popconfirm,
  Space,
  Switch,
  Tag,
  Typography,
  message,
} from "antd";
import { DeleteOutlined, PlusOutlined, StopOutlined, SyncOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import { useCallback, useEffect, useMemo, useState } from "react";

import {
  addAdminRoot,
  adminScan,
  fetchAdminRoots,
  fetchAdminScanJobs,
  fetchAdminScanSettings,
  fetchHeicTools,
  removeAdminRoot,
  stopAdminScanJob,
  updateAdminScanSettings,
} from "../api/photoApi";
import { useAdminOutletContext } from "../layouts/adminContext";
import type { ScanJobItem } from "../types";

const SCAN_STATUS_MAP: Record<string, { color: string; label: string }> = {
  queued: { color: "default", label: "排队中" },
  running: { color: "processing", label: "扫描中" },
  success: { color: "success", label: "已完成" },
  stopped: { color: "warning", label: "已停止" },
  failed: { color: "error", label: "失败" },
};

function formatDateTime(ts: number | null): string {
  if (!ts) {
    return "-";
  }
  return dayjs.unix(ts).format("YYYY-MM-DD HH:mm:ss");
}

function renderJobMetrics(job: ScanJobItem): string {
  return `扫描 ${job.scanned_files} | 媒体 ${job.media_files} | 新增 ${job.indexed_files} | 更新 ${job.updated_files} | 删除 ${job.removed_files} | 去重 ${job.deduped_files}`;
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
    return dayjs.unix(nextScanAt).format("YYYY-MM-DD HH:mm:ss");
  }, [scanSettingQuery.data?.next_scan_at]);

  const hasVips = (heicQuery.data?.tools ?? []).includes("vipsthumbnail");
  const hasFfmpeg = (heicQuery.data?.tools ?? []).includes("ffmpeg");
  const hasFfprobe = (heicQuery.data?.tools ?? []).includes("ffprobe");
  const activeScanJob = useMemo(() => {
    return (scanJobsQuery.data ?? []).find((job) => job.status === "queued" || job.status === "running");
  }, [scanJobsQuery.data]);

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
      // Web 端仅允许按“已配置目录”发起扫描，不再支持临时目录扫描。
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
        apiMessage.success("已发送停止请求，正在提交已扫描结果");
        void scanJobsQuery.refetch();
      } catch (error) {
        handleApiError(error, "停止扫描任务失败");
      } finally {
        setStoppingJobId(null);
      }
    },
    [apiMessage, handleApiError, scanJobsQuery, token]
  );

  return (
    <div className="admin-page-grid">
      {contextHolder}

      <Card className="page-card" bordered={false}>
        <Divider orientation="left" plain>
          目录管理与扫描任务
        </Divider>

        <div className="page-row">
          <Input
            size="large"
            placeholder="输入新的照片目录绝对路径"
            value={newRootPath}
            onChange={(event) => setNewRootPath(event.target.value)}
          />
          <Button size="large" icon={<PlusOutlined />} loading={addingRoot} onClick={() => void handleAddRoot()}>
            添加目录
          </Button>
        </div>

        <List
          className="roots-list"
          loading={rootsQuery.isLoading}
          dataSource={rootsQuery.data ?? []}
          locale={{ emptyText: "暂无目录，请先添加" }}
          renderItem={(item) => (
            <List.Item
              actions={[
                <Popconfirm
                  key={`delete-${item.id}`}
                  title="确认移除目录？"
                  description="移除后不会再扫描此目录"
                  onConfirm={() => void handleDeleteRoot(item.id)}
                  okText="移除"
                  cancelText="取消"
                >
                  <Button danger size="small" icon={<DeleteOutlined />}>
                    移除
                  </Button>
                </Popconfirm>,
              ]}
            >
              <Typography.Text ellipsis={{ tooltip: item.root_path }}>{item.root_path}</Typography.Text>
            </List.Item>
          )}
        />

        <div className="page-row">
          <Typography.Text type="secondary">扫描将覆盖当前已配置目录</Typography.Text>
          <Button
            type="primary"
            size="large"
            icon={<SyncOutlined />}
            loading={startingScan || Boolean(activeScanJob)}
            disabled={Boolean(activeScanJob)}
            onClick={() => void handleStartScan()}
          >
            立即扫描
          </Button>
        </div>

        <Divider orientation="left" plain>
          定时扫描
        </Divider>

        <div className="scan-setting-row">
          <Space size="large" wrap>
            <Space>
              <span className="label">启用</span>
              <Switch checked={scanEnabledDraft} onChange={setScanEnabledDraft} />
            </Space>
            <Space>
              <span className="label">间隔（秒）</span>
              <InputNumber
                min={60}
                max={86400}
                step={60}
                value={scanIntervalDraft}
                onChange={(value) => setScanIntervalDraft(Number(value) || 60)}
              />
            </Space>
            <Button loading={savingScanSettings} onClick={() => void handleSaveScanSettings()}>
              保存设置
            </Button>
          </Space>
          <Typography.Text type="secondary">下次扫描时间：{nextScanText}</Typography.Text>
        </div>

        {activeScanJob ? (
          <Alert
            showIcon
            type="info"
            className="scan-job-alert"
            message={
              activeScanJob.stop_requested
                ? `任务 ${activeScanJob.job_id} 正在停止`
                : `任务 ${activeScanJob.job_id} 正在执行`
            }
            description={
              <div className="scan-job-description">
                <div>{renderJobMetrics(activeScanJob)}</div>
                <Typography.Text type="secondary" ellipsis={{ tooltip: activeScanJob.current_file ?? "" }}>
                  当前文件：
                  {activeScanJob.current_file ??
                    (activeScanJob.stop_requested ? "正在收尾提交..." : "准备中...")}
                </Typography.Text>
                <Space>
                  <Button
                    danger
                    icon={<StopOutlined />}
                    loading={stoppingJobId === activeScanJob.job_id}
                    disabled={activeScanJob.stop_requested}
                    onClick={() => void handleStopScan(activeScanJob.job_id)}
                  >
                    停止任务
                  </Button>
                  {activeScanJob.stop_requested && <Tag color="warning">已请求停止</Tag>}
                </Space>
              </div>
            }
          />
        ) : (
          <Typography.Text type="secondary">当前无运行中的扫描任务</Typography.Text>
        )}

        <List
          className="scan-jobs-list"
          loading={scanJobsQuery.isLoading}
          dataSource={scanJobsQuery.data ?? []}
          locale={{ emptyText: "暂无扫描任务" }}
          renderItem={(item) => {
            const status = SCAN_STATUS_MAP[item.status] ?? {
              color: "default",
              label: item.status,
            };
            return (
              <List.Item>
                <div className="scan-job-item">
                  <Space size={8} wrap>
                    <Typography.Text code>{item.job_id}</Typography.Text>
                    <Tag color={status.color}>{status.label}</Tag>
                    <Tag>{item.trigger === "manual" ? "手动" : "定时"}</Tag>
                    {item.stop_requested && <Tag color="warning">已请求停止</Tag>}
                  </Space>

                  <Typography.Text type="secondary">{renderJobMetrics(item)}</Typography.Text>

                  <Typography.Text type="secondary">
                    开始：{formatDateTime(item.started_at)}，结束：{formatDateTime(item.finished_at)}
                  </Typography.Text>

                  {item.error_message && <Typography.Text type="danger">{item.error_message}</Typography.Text>}
                </div>
              </List.Item>
            );
          }}
        />
      </Card>

      <Card className="page-card" bordered={false}>
        <Divider orientation="left" plain>
          工具环境检测
        </Divider>

        {heicQuery.data ? (
          <Space direction="vertical" size={10} style={{ width: "100%" }}>
            <Alert
              showIcon
              type={hasVips ? "success" : "warning"}
              message={
                hasVips
                  ? "vipsthumbnail 已就绪：图片缩略图能力正常"
                  : "未检测到 vipsthumbnail：图片缩略图能力不可用"
              }
            />
            <Alert
              showIcon
              type={hasFfmpeg ? "success" : "warning"}
              message={
                hasFfmpeg
                  ? "ffmpeg 已就绪：视频预览封面生成能力正常"
                  : "未检测到 ffmpeg：视频预览封面生成不可用"
              }
            />
            <Alert
              showIcon
              type={hasFfprobe ? "success" : "warning"}
              message={
                hasFfprobe
                  ? "ffprobe 已就绪：视频元信息提取能力正常"
                  : "未检测到 ffprobe：视频时长/编码等元信息提取不可用"
              }
            />
            <Typography.Text type="secondary">
              已检测工具：{heicQuery.data.tools.join(", ") || "无"}
            </Typography.Text>
          </Space>
        ) : (
          <Typography.Text type="secondary">正在检测工具环境...</Typography.Text>
        )}
      </Card>
    </div>
  );
}
