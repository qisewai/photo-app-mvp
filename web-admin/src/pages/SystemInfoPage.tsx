import { useQuery } from "@tanstack/react-query";
import { Card, Col, Progress, Row, Skeleton, Table, Tag, Typography } from "antd";
import { useEffect, useMemo } from "react";

import { fetchAdminSystemInfo } from "../api/photoApi";
import { useAdminOutletContext } from "../layouts/adminContext";

function formatBytes(value: number): string {
  if (!Number.isFinite(value) || value <= 0) {
    return "0 B";
  }
  const units = ["B", "KB", "MB", "GB", "TB", "PB"];
  let index = 0;
  let current = value;
  while (current >= 1024 && index < units.length - 1) {
    current /= 1024;
    index += 1;
  }
  return `${current.toFixed(current >= 10 || index === 0 ? 0 : 1)} ${units[index]}`;
}

function formatPercent(value: number): string {
  if (!Number.isFinite(value)) {
    return "0%";
  }
  return `${Math.max(0, value).toFixed(1)}%`;
}

function formatDuration(totalSeconds: number): string {
  if (!Number.isFinite(totalSeconds) || totalSeconds <= 0) {
    return "0 秒";
  }
  const seconds = Math.floor(totalSeconds);
  const days = Math.floor(seconds / 86400);
  const hours = Math.floor((seconds % 86400) / 3600);
  const minutes = Math.floor((seconds % 3600) / 60);
  return `${days} 天 ${hours} 小时 ${minutes} 分`;
}

export function SystemInfoPage() {
  const { token, handleApiError } = useAdminOutletContext();

  const systemQuery = useQuery({
    queryKey: ["systemInfo", token],
    queryFn: () => fetchAdminSystemInfo(token),
    retry: 1,
    refetchInterval: 3000,
  });

  useEffect(() => {
    if (!systemQuery.error) {
      return;
    }
    handleApiError(systemQuery.error, "读取设备信息失败");
  }, [handleApiError, systemQuery.error]);

  const diskRows = useMemo(() => {
    return (systemQuery.data?.disks ?? []).map((disk, index) => ({
      key: `${disk.mount_point}-${index}`,
      ...disk,
      usagePercent:
        disk.total_bytes > 0 ? (disk.used_bytes / disk.total_bytes) * 100 : 0,
    }));
  }, [systemQuery.data?.disks]);

  if (systemQuery.isLoading || !systemQuery.data) {
    return (
      <div className="admin-page-grid">
        <Card className="page-card" bordered={false}>
          <Skeleton active paragraph={{ rows: 6 }} />
        </Card>
      </div>
    );
  }

  const info = systemQuery.data;
  const memoryUsagePercent =
    info.total_memory_bytes > 0 ? (info.used_memory_bytes / info.total_memory_bytes) * 100 : 0;
  const swapUsagePercent =
    info.total_swap_bytes > 0 ? (info.used_swap_bytes / info.total_swap_bytes) * 100 : 0;

  return (
    <div className="admin-page-grid">
      <Row gutter={[12, 12]}>
        <Col xs={24} md={12} xl={6}>
          <Card className="page-card metric-card-blue" bordered={false}>
            <Typography.Text type="secondary">CPU 占用</Typography.Text>
            <Typography.Title level={3}>{formatPercent(info.cpu_usage_percent)}</Typography.Title>
            <Tag color="blue">核心数 {info.cpu_cores}</Tag>
            <Tag color="purple">进程占用 {formatPercent(info.process_cpu_usage_percent)}</Tag>
          </Card>
        </Col>

        <Col xs={24} md={12} xl={6}>
          <Card className="page-card metric-card-green" bordered={false}>
            <Typography.Text type="secondary">系统内存</Typography.Text>
            <Typography.Title level={4}>
              {formatBytes(info.used_memory_bytes)} / {formatBytes(info.total_memory_bytes)}
            </Typography.Title>
            <Progress percent={Number(memoryUsagePercent.toFixed(1))} size="small" />
          </Card>
        </Col>

        <Col xs={24} md={12} xl={6}>
          <Card className="page-card metric-card-purple" bordered={false}>
            <Typography.Text type="secondary">后台程序内存</Typography.Text>
            <Typography.Title level={4}>{formatBytes(info.process_memory_bytes)}</Typography.Title>
            <Typography.Text type="secondary">
              虚拟内存：{formatBytes(info.process_virtual_memory_bytes)}
            </Typography.Text>
            <br />
            <Typography.Text type="secondary">
              后台 CPU：{formatPercent(info.process_cpu_usage_percent)}
            </Typography.Text>
          </Card>
        </Col>

        <Col xs={24} md={12} xl={6}>
          <Card className="page-card metric-card-amber" bordered={false}>
            <Typography.Text type="secondary">交换分区 / 运行时长</Typography.Text>
            <Typography.Title level={4}>
              {formatBytes(info.used_swap_bytes)} / {formatBytes(info.total_swap_bytes)}
            </Typography.Title>
            <Progress percent={Number(swapUsagePercent.toFixed(1))} size="small" />
            <Typography.Text type="secondary">运行时长：{formatDuration(info.uptime_secs)}</Typography.Text>
          </Card>
        </Col>
      </Row>

      <Card className="page-card" bordered={false}>
        <div className="system-meta-grid">
          <div>
            <Typography.Text type="secondary">主机名</Typography.Text>
            <Typography.Paragraph>{info.hostname}</Typography.Paragraph>
          </div>
          <div>
            <Typography.Text type="secondary">系统版本</Typography.Text>
            <Typography.Paragraph>
              {info.os_name} {info.os_version}
            </Typography.Paragraph>
          </div>
          <div>
            <Typography.Text type="secondary">内核版本</Typography.Text>
            <Typography.Paragraph>{info.kernel_version}</Typography.Paragraph>
          </div>
        </div>
      </Card>

      <Card className="page-card" bordered={false}>
        <Typography.Title level={5}>磁盘容量</Typography.Title>
        <Table
          rowKey="key"
          size="small"
          pagination={false}
          dataSource={diskRows}
          columns={[
            {
              title: "磁盘",
              dataIndex: "name",
              key: "name",
            },
            {
              title: "挂载点",
              dataIndex: "mount_point",
              key: "mount_point",
            },
            {
              title: "文件系统",
              dataIndex: "file_system",
              key: "file_system",
            },
            {
              title: "容量",
              key: "capacity",
              render: (_, row) => `${formatBytes(row.used_bytes)} / ${formatBytes(row.total_bytes)}`,
            },
            {
              title: "可用",
              key: "available",
              render: (_, row) => formatBytes(row.available_bytes),
            },
            {
              title: "占用率",
              key: "usage",
              render: (_, row) => (
                <div className="disk-usage-cell">
                  <Progress percent={Number(row.usagePercent.toFixed(1))} size="small" />
                </div>
              ),
            },
          ]}
        />
      </Card>
    </div>
  );
}
