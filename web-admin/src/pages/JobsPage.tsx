import { useQuery } from "@tanstack/react-query";
import { Alert, Button, Card, Input, List, Space, Tag, Typography, message } from "antd";
import { StopOutlined, SyncOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import { useCallback, useEffect, useMemo, useState } from "react";

import { adminScan, fetchAdminScanJobs, stopAdminScanJob } from "../api/photoApi";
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

export function JobsPage() {
  const { token, handleApiError } = useAdminOutletContext();
  const [apiMessage, contextHolder] = message.useMessage();

  const [scanPath, setScanPath] = useState("");
  const [startingScan, setStartingScan] = useState(false);
  const [stoppingJobId, setStoppingJobId] = useState<string | null>(null);

  const scanJobsQuery = useQuery({
    queryKey: ["scanJobs", token],
    queryFn: () => fetchAdminScanJobs(token, 50),
    retry: 1,
    refetchInterval: 1200,
  });

  useEffect(() => {
    if (!scanJobsQuery.error) {
      return;
    }
    handleApiError(scanJobsQuery.error, "获取扫描任务失败");
  }, [handleApiError, scanJobsQuery.error]);

  const activeScanJob = useMemo(() => {
    return (scanJobsQuery.data ?? []).find(
      (job) => job.status === "queued" || job.status === "running"
    );
  }, [scanJobsQuery.data]);

  const handleStartScan = useCallback(async () => {
    const pathText = scanPath.trim();

    try {
      setStartingScan(true);
      const job = await adminScan(token, pathText || undefined);
      apiMessage.success(`扫描任务已创建：${job.job_id}`);
      void scanJobsQuery.refetch();
    } catch (error) {
      handleApiError(error, "创建扫描任务失败");
    } finally {
      setStartingScan(false);
    }
  }, [apiMessage, handleApiError, scanJobsQuery, scanPath, token]);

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
        <div className="page-row">
          <Input
            size="large"
            placeholder="可选：临时扫描目录；留空按“已配置目录”扫描"
            value={scanPath}
            onChange={(event) => setScanPath(event.target.value)}
          />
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
      </Card>

      <Card className="page-card" bordered={false}>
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
                    {item.root_path && <Tag color="blue">临时目录</Tag>}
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
    </div>
  );
}
