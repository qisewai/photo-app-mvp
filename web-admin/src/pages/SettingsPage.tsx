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
  Typography,
  message,
} from "antd";
import { DeleteOutlined, PlusOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import { useCallback, useEffect, useMemo, useState } from "react";

import {
  addAdminRoot,
  fetchAdminRoots,
  fetchAdminScanSettings,
  fetchHeicTools,
  removeAdminRoot,
  updateAdminScanSettings,
} from "../api/photoApi";
import { useAdminOutletContext } from "../layouts/adminContext";

export function SettingsPage() {
  const { token, handleApiError } = useAdminOutletContext();
  const [apiMessage, contextHolder] = message.useMessage();

  const [refreshNonce, setRefreshNonce] = useState(0);
  const [newRootPath, setNewRootPath] = useState("");
  const [addingRoot, setAddingRoot] = useState(false);
  const [scanEnabledDraft, setScanEnabledDraft] = useState(false);
  const [scanIntervalDraft, setScanIntervalDraft] = useState(900);
  const [savingScanSettings, setSavingScanSettings] = useState(false);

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

  useEffect(() => {
    const errors = [rootsQuery.error, scanSettingQuery.error, heicQuery.error].filter(Boolean);
    if (errors.length === 0) {
      return;
    }
    handleApiError(errors[0], "加载系统设置失败");
  }, [handleApiError, heicQuery.error, rootsQuery.error, scanSettingQuery.error]);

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

  return (
    <div className="admin-page-grid">
      {contextHolder}

      <Card className="page-card" bordered={false}>
        <Divider orientation="left" plain>
          目录管理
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
      </Card>

      <Card className="page-card" bordered={false}>
        <Divider orientation="left" plain>
          缩略图引擎检测
        </Divider>

        {heicQuery.data ? (
          <Alert
            showIcon
            type={hasVips ? "success" : "warning"}
            message={
              hasVips
                ? `已启用 libvips（vipsthumbnail）缩略图加速，可用工具：${heicQuery.data.tools.join(", ")}`
                : `未检测到 vipsthumbnail，预览图接口将报错。请先安装 vipsthumbnail。当前可用工具：${heicQuery.data.tools.join(", ") || "无"}`
            }
          />
        ) : (
          <Typography.Text type="secondary">正在检测缩略图引擎...</Typography.Text>
        )}
      </Card>
    </div>
  );
}
