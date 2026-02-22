import { useQuery } from "@tanstack/react-query";
import { Card, Progress, Table, Tag, Typography, Skeleton, Tooltip } from "antd";
import {
  DesktopOutlined,
  CloudOutlined,
  DatabaseOutlined,
  ClockCircleOutlined,
  HddOutlined,
} from "@ant-design/icons";
import { useEffect, useMemo } from "react";

import { fetchAdminSystemInfo } from "../api/photoApi";
import { useAdminOutletContext } from "../layouts/adminContext";

const { Text } = Typography;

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
  
  if (days > 0) {
    return `${days} 天 ${hours} 小时`;
  }
  if (hours > 0) {
    return `${hours} 小时 ${minutes} 分钟`;
  }
  return `${minutes} 分钟`;
}

function getProgressStatus(percent: number): "success" | "normal" | "exception" | "active" {
  if (percent < 60) return "success";
  if (percent < 80) return "normal";
  return "exception";
}

interface StatCardProps {
  title: string;
  value: string;
  icon: React.ReactNode;
  color: "blue" | "green" | "purple" | "amber" | "cyan";
  subtitle?: string;
  children?: React.ReactNode;
}

function StatCard({ title, value, icon, color, subtitle, children }: StatCardProps) {
  const colorMap = {
    blue: { bg: "#eff6ff", icon: "#3b82f6", border: "#bfdbfe" },
    green: { bg: "#f0fdf4", icon: "#22c55e", border: "#bbf7d0" },
    purple: { bg: "#faf5ff", icon: "#8b5cf6", border: "#e9d5ff" },
    amber: { bg: "#fffbeb", icon: "#f59e0b", border: "#fde68a" },
    cyan: { bg: "#ecfeff", icon: "#06b6d4", border: "#a5f3fc" },
  };

  const colors = colorMap[color];

  return (
    <Card
      bordered={false}
      style={{
        borderRadius: 16,
        background: "rgba(255, 255, 255, 0.9)",
        border: `1px solid ${colors.border}`,
        boxShadow: "0 4px 20px rgba(0, 0, 0, 0.05)",
      }}
      bodyStyle={{ padding: 20 }}
    >
      <div style={{ display: "flex", alignItems: "flex-start", gap: 16 }}>
        <div
          style={{
            width: 48,
            height: 48,
            borderRadius: 12,
            background: colors.bg,
            display: "flex",
            alignItems: "center",
            justifyContent: "center",
            fontSize: 24,
            color: colors.icon,
            flexShrink: 0,
          }}
        >
          {icon}
        </div>
        <div style={{ flex: 1, minWidth: 0 }}>
          <Text type="secondary" style={{ fontSize: 13, fontWeight: 500 }}>
            {title}
          </Text>
          <div
            style={{
              fontSize: 28,
              fontWeight: 700,
              color: "var(--text-main)",
              marginTop: 4,
              lineHeight: 1.2,
            }}
          >
            {value}
          </div>
          {subtitle && (
            <Text type="secondary" style={{ fontSize: 12, marginTop: 4, display: "block" }}>
              {subtitle}
            </Text>
          )}
          {children}
        </div>
      </div>
    </Card>
  );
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
      usagePercent: disk.total_bytes > 0 ? (disk.used_bytes / disk.total_bytes) * 100 : 0,
    }));
  }, [systemQuery.data?.disks]);

  if (systemQuery.isLoading || !systemQuery.data) {
    return (
      <div className="admin-page-grid">
        <Card className="page-card" bordered={false}>
          <Skeleton active paragraph={{ rows: 8 }} />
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
      {/* Stats Grid */}
      <div
        style={{
          display: "grid",
          gridTemplateColumns: "repeat(auto-fit, minmax(280px, 1fr))",
          gap: 16,
        }}
      >
        <StatCard
          title="CPU 使用率"
          value={formatPercent(info.cpu_usage_percent)}
          icon={<CloudOutlined />}
          color="blue"
          subtitle={`${info.cpu_cores} 核心 · 进程占用 ${formatPercent(info.process_cpu_usage_percent)}`}
        >
          <Progress
            percent={Number(info.cpu_usage_percent.toFixed(1))}
            size="small"
            status={getProgressStatus(info.cpu_usage_percent)}
            showInfo={false}
            style={{ marginTop: 12 }}
          />
        </StatCard>

        <StatCard
          title="内存使用"
          value={`${formatBytes(info.used_memory_bytes)}`}
          icon={<DatabaseOutlined />}
          color="green"
          subtitle={`总计 ${formatBytes(info.total_memory_bytes)}`}
        >
          <Progress
            percent={Number(memoryUsagePercent.toFixed(1))}
            size="small"
            status={getProgressStatus(memoryUsagePercent)}
            showInfo={false}
            style={{ marginTop: 12 }}
          />
        </StatCard>

        <StatCard
          title="应用内存"
          value={formatBytes(info.process_memory_bytes)}
          icon={<CloudOutlined />}
          color="purple"
          subtitle={`虚拟内存 ${formatBytes(info.process_virtual_memory_bytes)}`}
        />

        <StatCard
          title="运行时长"
          value={formatDuration(info.uptime_secs)}
          icon={<ClockCircleOutlined />}
          color="amber"
          subtitle={`交换分区 ${formatBytes(info.used_swap_bytes)} / ${formatBytes(info.total_swap_bytes)}`}
        >
          <Progress
            percent={Number(swapUsagePercent.toFixed(1))}
            size="small"
            status={getProgressStatus(swapUsagePercent)}
            showInfo={false}
            style={{ marginTop: 12 }}
          />
        </StatCard>
      </div>

      {/* System Info Card */}
      <Card
        className="page-card"
        bordered={false}
        title={
          <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <DesktopOutlined style={{ color: "var(--primary)" }} />
            <span>系统信息</span>
          </div>
        }
      >
        <div
          style={{
            display: "grid",
            gridTemplateColumns: "repeat(auto-fit, minmax(200px, 1fr))",
            gap: 20,
          }}
        >
          <div
            style={{
              padding: 16,
              background: "rgba(248, 250, 252, 0.8)",
              borderRadius: 12,
              border: "1px solid rgba(15, 23, 42, 0.06)",
            }}
          >
            <Text type="secondary" style={{ fontSize: 12, fontWeight: 500 }}>
              主机名
            </Text>
            <div
              style={{
                fontSize: 15,
                fontWeight: 600,
                color: "var(--text-main)",
                marginTop: 4,
              }}
            >
              {info.hostname}
            </div>
          </div>

          <div
            style={{
              padding: 16,
              background: "rgba(248, 250, 252, 0.8)",
              borderRadius: 12,
              border: "1px solid rgba(15, 23, 42, 0.06)",
            }}
          >
            <Text type="secondary" style={{ fontSize: 12, fontWeight: 500 }}>
              操作系统
            </Text>
            <div
              style={{
                fontSize: 15,
                fontWeight: 600,
                color: "var(--text-main)",
                marginTop: 4,
              }}
            >
              {info.os_name} {info.os_version}
            </div>
          </div>

          <div
            style={{
              padding: 16,
              background: "rgba(248, 250, 252, 0.8)",
              borderRadius: 12,
              border: "1px solid rgba(15, 23, 42, 0.06)",
            }}
          >
            <Text type="secondary" style={{ fontSize: 12, fontWeight: 500 }}>
              内核版本
            </Text>
            <div
              style={{
                fontSize: 15,
                fontWeight: 600,
                color: "var(--text-main)",
                marginTop: 4,
              }}
            >
              {info.kernel_version}
            </div>
          </div>

          <div
            style={{
              padding: 16,
              background: "rgba(248, 250, 252, 0.8)",
              borderRadius: 12,
              border: "1px solid rgba(15, 23, 42, 0.06)",
            }}
          >
            <Text type="secondary" style={{ fontSize: 12, fontWeight: 500 }}>
              架构信息
            </Text>
            <div
              style={{
                fontSize: 15,
                fontWeight: 600,
                color: "var(--text-main)",
                marginTop: 4,
              }}
            >
              {info.cpu_cores} 核 CPU
            </div>
          </div>
        </div>
      </Card>

      {/* Disk Usage Card */}
      <Card
        className="page-card"
        bordered={false}
        title={
          <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <HddOutlined style={{ color: "var(--primary)" }} />
            <span>磁盘容量</span>
          </div>
        }
      >
        <Table
          rowKey="key"
          size="middle"
          pagination={false}
          dataSource={diskRows}
          columns={[
            {
              title: "磁盘",
              dataIndex: "name",
              key: "name",
              render: (name: string) => (
                <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
                  <HddOutlined style={{ color: "var(--text-sub)" }} />
                  <span style={{ fontWeight: 500 }}>{name}</span>
                </div>
              ),
            },
            {
              title: "挂载点",
              dataIndex: "mount_point",
              key: "mount_point",
              render: (point: string) => <Tag color="default">{point}</Tag>,
            },
            {
              title: "文件系统",
              dataIndex: "file_system",
              key: "file_system",
              render: (fs: string) => <Text type="secondary">{fs}</Text>,
            },
            {
              title: "容量",
              key: "capacity",
              render: (_, row) => (
                <Tooltip title={`可用: ${formatBytes(row.available_bytes)}`}>
                  <span>
                    {formatBytes(row.used_bytes)} / {formatBytes(row.total_bytes)}
                  </span>
                </Tooltip>
              ),
            },
            {
              title: "使用率",
              key: "usage",
              width: 200,
              render: (_, row) => (
                <div style={{ display: "flex", alignItems: "center", gap: 12 }}>
                  <Progress
                    percent={Number(row.usagePercent.toFixed(1))}
                    size="small"
                    status={getProgressStatus(row.usagePercent)}
                    style={{ flex: 1, minWidth: 100 }}
                  />
                  <span
                    style={{
                      fontSize: 12,
                      fontWeight: 600,
                      color:
                        row.usagePercent > 80
                          ? "#ef4444"
                          : row.usagePercent > 60
                          ? "#f59e0b"
                          : "#22c55e",
                      minWidth: 45,
                      textAlign: "right",
                    }}
                  >
                    {row.usagePercent.toFixed(1)}%
                  </span>
                </div>
              ),
            },
          ]}
        />
      </Card>
    </div>
  );
}
