import { useQuery } from "@tanstack/react-query";
import { Alert, Button, Card, Input, List, Popconfirm, Space, Switch, Tag, Typography, message } from "antd";
import { DeleteOutlined, UserAddOutlined } from "@ant-design/icons";
import { useCallback, useEffect, useState } from "react";

import { createAdminUser, deleteAdminUser, fetchAdminUsers, updateAdminUserPassword } from "../api/photoApi";
import { useAdminOutletContext } from "../layouts/adminContext";

export function UsersPage() {
  const { token, me, handleApiError } = useAdminOutletContext();
  const [apiMessage, contextHolder] = message.useMessage();

  const [refreshNonce, setRefreshNonce] = useState(0);
  const [newUsername, setNewUsername] = useState("");
  const [newUserPassword, setNewUserPassword] = useState("");
  const [newUserIsAdmin, setNewUserIsAdmin] = useState(false);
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

  const handleCreateUser = useCallback(async () => {
    const username = newUsername.trim();
    const password = newUserPassword.trim();
    if (!username || !password) {
      apiMessage.warning("请填写用户名和密码");
      return;
    }

    try {
      setCreatingUser(true);
      await createAdminUser(token, {
        username,
        password,
        is_admin: newUserIsAdmin,
      });
      setNewUsername("");
      setNewUserPassword("");
      setNewUserIsAdmin(false);
      apiMessage.success("用户创建成功");
      setRefreshNonce((value) => value + 1);
    } catch (error) {
      handleApiError(error, "创建用户失败");
    } finally {
      setCreatingUser(false);
    }
  }, [apiMessage, handleApiError, newUserIsAdmin, newUserPassword, newUsername, token]);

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
        <Alert type="warning" showIcon message="仅管理员可访问用户管理页面" />
      </Card>
    );
  }

  return (
    <div className="admin-page-grid">
      {contextHolder}

      <Card className="page-card" bordered={false}>
        <div className="create-user-row">
          <Input placeholder="新用户名" value={newUsername} onChange={(event) => setNewUsername(event.target.value)} />
          <Input.Password
            placeholder="新用户密码"
            value={newUserPassword}
            onChange={(event) => setNewUserPassword(event.target.value)}
          />
          <Space>
            <Switch checked={newUserIsAdmin} onChange={setNewUserIsAdmin} />
            <span className="label">管理员</span>
          </Space>
          <Button
            type="dashed"
            icon={<UserAddOutlined />}
            loading={creatingUser}
            onClick={() => void handleCreateUser()}
          >
            创建用户
          </Button>
        </div>
      </Card>

      <Card className="page-card" bordered={false}>
        <List
          className="users-list"
          loading={usersQuery.isLoading}
          dataSource={usersQuery.data ?? []}
          locale={{ emptyText: "暂无用户" }}
          renderItem={(item) => (
            <List.Item>
              <div className="user-item-content">
                <Space size={8} wrap>
                  <Typography.Text strong>{item.username}</Typography.Text>
                  {item.is_admin && <Tag color="gold">管理员</Tag>}
                  <Tag color={item.auto_scan_enabled ? "green" : "default"}>
                    定时扫描：{item.auto_scan_enabled ? "开启" : "关闭"}
                  </Tag>
                  <Tag>间隔：{item.scan_interval_secs}s</Tag>
                </Space>

                <Space className="user-password-actions" wrap>
                  <Input.Password
                    size="small"
                    placeholder="设置新密码"
                    value={passwordDraftByUserId[item.id] ?? ""}
                    onChange={(event) =>
                      setPasswordDraftByUserId((prev) => ({
                        ...prev,
                        [item.id]: event.target.value,
                      }))
                    }
                  />
                  <Button
                    size="small"
                    loading={updatingPasswordUserId === item.id}
                    onClick={() => void handleUpdateUserPassword(item.id)}
                  >
                    更新密码
                  </Button>
                  <Popconfirm
                    title="确认删除用户？"
                    description={`删除 ${item.username} 后将级联清理该用户目录、媒体索引与备份记录`}
                    okText="删除"
                    cancelText="取消"
                    okButtonProps={{ danger: true }}
                    disabled={item.id === me.user_id}
                    onConfirm={() => void handleDeleteUser(item.id)}
                  >
                    <Button
                      danger
                      size="small"
                      icon={<DeleteOutlined />}
                      loading={deletingUserId === item.id}
                      disabled={item.id === me.user_id}
                    >
                      删除用户
                    </Button>
                  </Popconfirm>
                </Space>
              </div>
            </List.Item>
          )}
        />
      </Card>
    </div>
  );
}
