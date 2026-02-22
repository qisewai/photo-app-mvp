import { useQuery } from "@tanstack/react-query";
import { Alert, Avatar, Badge, Button, Card, Input, List, Popconfirm, Switch, Tag, Typography, message } from "antd";
import {
  DeleteOutlined,
  UserAddOutlined,
  UserOutlined,
  CrownOutlined,
  SafetyOutlined,
  ClockCircleOutlined,
  KeyOutlined,
  SearchOutlined,
} from "@ant-design/icons";
import { useCallback, useEffect, useMemo, useState } from "react";

import { createAdminUser, deleteAdminUser, fetchAdminUsers, updateAdminUserPassword } from "../api/photoApi";
import { useAdminOutletContext } from "../layouts/adminContext";

const { Text } = Typography;

function getAvatarColor(username: string | undefined): string {
  if (!username) return "#3b82f6";
  const colors: string[] = ["#3b82f6", "#8b5cf6", "#22c55e", "#f59e0b", "#ef4444", "#06b6d4", "#ec4899"];
  let hash = 0;
  for (let i = 0; i < username.length; i++) {
    hash = username.charCodeAt(i) + ((hash << 5) - hash);
  }
  const index = Math.abs(hash) % colors.length;
  return colors[index] ?? "#3b82f6";
}

function getInitials(username: string | undefined): string {
  if (!username) return "??";
  return username.slice(0, 2).toUpperCase();
}

function formatDuration(seconds: number): string {
  if (seconds < 60) {
    return `${seconds}秒`;
  }
  if (seconds < 3600) {
    return `${Math.floor(seconds / 60)}分钟`;
  }
  if (seconds < 86400) {
    return `${Math.floor(seconds / 3600)}小时`;
  }
  return `${Math.floor(seconds / 86400)}天`;
}

interface UserFormData {
  username: string;
  password: string;
  isAdmin: boolean;
}

export function UsersPage() {
  const { token, me, handleApiError } = useAdminOutletContext();
  const [apiMessage, contextHolder] = message.useMessage();

  const [refreshNonce, setRefreshNonce] = useState(0);
  const [searchQuery, setSearchQuery] = useState("");
  const [newUserForm, setNewUserForm] = useState<UserFormData>({
    username: "",
    password: "",
    isAdmin: false,
  });
  const [creatingUser, setCreatingUser] = useState(false);
  const [passwordDraftByUserId, setPasswordDraftByUserId] = useState<Record<number, string>>({});
  const [updatingPasswordUserId, setUpdatingPasswordUserId] = useState<number | null>(null);
  const [deletingUserId, setDeletingUserId] = useState<number | null>(null);

  const usersQuery = useQuery({
    queryKey: ["adminUsers", token, refreshNonce],
    enabled: me.is_admin,
    queryFn: () => fetchAdminUsers(token),
    retry: 1,
  });

  useEffect(() => {
    if (!usersQuery.error) {
      return;
    }
    handleApiError(usersQuery.error, "读取用户列表失败");
  }, [handleApiError, usersQuery.error]);

  const filteredUsers = useMemo(() => {
    const users = usersQuery.data ?? [];
    if (!searchQuery.trim()) {
      return users;
    }
    const query = searchQuery.toLowerCase();
    return users.filter(
      (u) =>
        u.username.toLowerCase().includes(query) ||
        (u.is_admin && "admin".includes(query))
    );
  }, [usersQuery.data, searchQuery]);

  const handleCreateUser = useCallback(async () => {
    const username = newUserForm.username.trim();
    const password = newUserForm.password.trim();
    if (!username || !password) {
      apiMessage.warning("请填写用户名和密码");
      return;
    }

    try {
      setCreatingUser(true);
      await createAdminUser(token, {
        username,
        password,
        is_admin: newUserForm.isAdmin,
      });
      setNewUserForm({ username: "", password: "", isAdmin: false });
      apiMessage.success("用户创建成功");
      setRefreshNonce((value) => value + 1);
    } catch (error) {
      handleApiError(error, "创建用户失败");
    } finally {
      setCreatingUser(false);
    }
  }, [apiMessage, handleApiError, newUserForm, token]);

  const handleUpdateUserPassword = useCallback(
    async (userId: number) => {
      const password = (passwordDraftByUserId[userId] ?? "").trim();
      if (!password) {
        apiMessage.warning("请输入新密码");
        return;
      }

      try {
        setUpdatingPasswordUserId(userId);
        await updateAdminUserPassword(token, userId, password);
        setPasswordDraftByUserId((prev) => ({ ...prev, [userId]: "" }));
        apiMessage.success("密码已更新");
      } catch (error) {
        handleApiError(error, "更新密码失败");
      } finally {
        setUpdatingPasswordUserId(null);
      }
    },
    [apiMessage, handleApiError, passwordDraftByUserId, token]
  );

  const handleDeleteUser = useCallback(
    async (userId: number) => {
      try {
        setDeletingUserId(userId);
        await deleteAdminUser(token, userId);
        apiMessage.success("用户已删除");
        setPasswordDraftByUserId((prev) => {
          const next = { ...prev };
          delete next[userId];
          return next;
        });
        setRefreshNonce((value) => value + 1);
      } catch (error) {
        handleApiError(error, "删除用户失败");
      } finally {
        setDeletingUserId(null);
      }
    },
    [apiMessage, handleApiError, token]
  );

  if (!me.is_admin) {
    return (
      <Card className="page-card" bordered={false}>
        <Alert
          type="warning"
          showIcon
          message="权限不足"
          description="仅管理员可访问用户管理页面"
        />
      </Card>
    );
  }

  return (
    <div className="admin-page-grid">
      {contextHolder}

      {/* Create User Card */}
      <Card
        className="page-card"
        bordered={false}
        title={
          <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <UserAddOutlined style={{ color: "var(--primary)" }} />
            <span>创建新用户</span>
          </div>
        }
      >
        <div
          style={{
            display: "grid",
            gridTemplateColumns: "repeat(auto-fit, minmax(200px, 1fr))",
            gap: 16,
            alignItems: "flex-end",
          }}
        >
          <div>
            <Text type="secondary" style={{ fontSize: 12, display: "block", marginBottom: 6 }}>
              用户名
            </Text>
            <Input
              placeholder="输入用户名"
              value={newUserForm.username}
              onChange={(e) =>
                setNewUserForm((prev) => ({ ...prev, username: e.target.value }))
              }
              prefix={<UserOutlined style={{ color: "var(--text-sub)" }} />}
              onPressEnter={() => void handleCreateUser()}
            />
          </div>

          <div>
            <Text type="secondary" style={{ fontSize: 12, display: "block", marginBottom: 6 }}>
              密码
            </Text>
            <Input.Password
              placeholder="设置密码"
              value={newUserForm.password}
              onChange={(e) =>
                setNewUserForm((prev) => ({ ...prev, password: e.target.value }))
              }
              prefix={<KeyOutlined style={{ color: "var(--text-sub)" }} />}
              onPressEnter={() => void handleCreateUser()}
            />
          </div>

          <div>
            <Text type="secondary" style={{ fontSize: 12, display: "block", marginBottom: 6 }}>
              权限
            </Text>
            <div
              style={{
                display: "flex",
                alignItems: "center",
                gap: 8,
                height: 32,
              }}
            >
              <Switch
                checked={newUserForm.isAdmin}
                onChange={(checked) =>
                  setNewUserForm((prev) => ({ ...prev, isAdmin: checked }))
                }
              />
              <span style={{ fontWeight: 500 }}>
                {newUserForm.isAdmin ? (
                  <span style={{ color: "#f59e0b" }}>
                    <CrownOutlined style={{ marginRight: 4 }} />
                    管理员
                  </span>
                ) : (
                  "普通用户"
                )}
              </span>
            </div>
          </div>

          <Button
            type="primary"
            icon={<UserAddOutlined />}
            loading={creatingUser}
            onClick={() => void handleCreateUser()}
          >
            创建用户
          </Button>
        </div>
      </Card>

      {/* Users List */}
      <Card
        className="page-card"
        bordered={false}
        title={
          <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <SafetyOutlined style={{ color: "var(--primary)" }} />
            <span>用户列表</span>
            <Badge count={filteredUsers.length} style={{ backgroundColor: "#8b5cf6" }} />
          </div>
        }
        extra={
          <Input
            placeholder="搜索用户..."
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            prefix={<SearchOutlined style={{ color: "var(--text-sub)" }} />}
            style={{ width: 200 }}
            allowClear
          />
        }
      >
        <List
          className="users-list"
          loading={usersQuery.isLoading}
          dataSource={filteredUsers}
          locale={{
            emptyText: (
              <div style={{ textAlign: "center", padding: "40px 20px", color: "var(--text-sub)" }}>
                <UserOutlined style={{ fontSize: 48, opacity: 0.3, marginBottom: 16 }} />
                <div>{searchQuery ? "未找到匹配的用户" : "暂无用户"}</div>
              </div>
            ),
          }}
          renderItem={(item) => (
            <List.Item
              style={{
                opacity: item.id === me.user_id ? 0.7 : 1,
                background: item.id === me.user_id ? "rgba(59, 130, 246, 0.04)" : undefined,
              }}
            >
              <div style={{ width: "100%" }}>
                <div
                  style={{
                    display: "flex",
                    alignItems: "flex-start",
                    gap: 16,
                    flexWrap: "wrap",
                  }}
                >
                  {/* Avatar & Info */}
                  <div style={{ display: "flex", alignItems: "center", gap: 12, flex: 1, minWidth: 200 }}>
                    <Avatar
                      size={48}
                      style={{
                        background: getAvatarColor(item.username),
                        fontWeight: 600,
                        fontSize: 16,
                      }}
                    >
                      {getInitials(item.username)}
                    </Avatar>
                    <div>
                      <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
                        <Text strong style={{ fontSize: 15 }}>
                          {item.username}
                        </Text>
                        {item.is_admin && (
                          <Tag color="gold" icon={<CrownOutlined />}>
                            管理员
                          </Tag>
                        )}
                        {item.id === me.user_id && (
                          <Tag color="blue" style={{ margin: 0 }}>
                            当前用户
                          </Tag>
                        )}
                      </div>
                      <div style={{ marginTop: 4, display: "flex", gap: 8, flexWrap: "wrap" }}>
                        <Tag
                          color={item.auto_scan_enabled ? "success" : "default"}
                          style={{ fontSize: 11 }}
                        >
                          定时扫描: {item.auto_scan_enabled ? "开启" : "关闭"}
                        </Tag>
                        {item.auto_scan_enabled && (
                          <Tag color="default" style={{ fontSize: 11 }}>
                            <ClockCircleOutlined style={{ marginRight: 4 }} />
                            {formatDuration(item.scan_interval_secs)}
                          </Tag>
                        )}
                      </div>
                    </div>
                  </div>

                  {/* Actions */}
                  <div style={{ marginLeft: "auto", display: "flex", gap: 8, flexWrap: "wrap" }}>
                    <Input.Password
                      size="middle"
                      placeholder="设置新密码"
                      value={passwordDraftByUserId[item.id] ?? ""}
                      onChange={(e) =>
                        setPasswordDraftByUserId((prev) => ({
                          ...prev,
                          [item.id]: e.target.value,
                        }))
                      }
                      style={{ width: 180 }}
                      disabled={item.id === me.user_id}
                    />
                    <Button
                      size="middle"
                      loading={updatingPasswordUserId === item.id}
                      onClick={() => void handleUpdateUserPassword(item.id)}
                      disabled={item.id === me.user_id}
                    >
                      更新密码
                    </Button>
                    <Popconfirm
                      title="确认删除用户？"
                      description={`删除 ${item.username} 后将级联清理该用户的所有数据`}
                      okText="删除"
                      cancelText="取消"
                      okButtonProps={{ danger: true }}
                      disabled={item.id === me.user_id}
                      onConfirm={() => void handleDeleteUser(item.id)}
                    >
                      <Button
                        danger
                        size="middle"
                        icon={<DeleteOutlined />}
                        loading={deletingUserId === item.id}
                        disabled={item.id === me.user_id}
                      >
                        删除
                      </Button>
                    </Popconfirm>
                  </div>
                </div>
              </div>
            </List.Item>
          )}
        />
      </Card>
    </div>
  );
}
