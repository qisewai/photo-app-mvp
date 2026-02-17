import { useQuery } from "@tanstack/react-query";
import {
  AppstoreOutlined,
  EnvironmentOutlined,
  HddOutlined,
  LogoutOutlined,
  PictureOutlined,
  ReloadOutlined,
  SettingOutlined,
  TeamOutlined,
  UnorderedListOutlined,
} from "@ant-design/icons";
import { Alert, Button, Layout, Menu, Space, Spin, Tag, Typography, message } from "antd";
import { useCallback, useEffect, useMemo, useState, type ReactNode } from "react";
import { Navigate, Outlet, useLocation, useNavigate } from "react-router-dom";

import { AuthExpiredError } from "../api/client";
import { adminMe } from "../api/photoApi";
import { TOKEN_EXPIRE_KEY, TOKEN_KEY } from "../constants/auth";

const { Sider, Header, Content } = Layout;

interface AdminNavItem {
  key: string; // 菜单路由键
  label: string; // 菜单显示文案
  icon: ReactNode; // 菜单图标
}

function getPageTitle(pathname: string): string {
  if (pathname.startsWith("/admin/map")) {
    return "地图";
  }
  if (pathname.startsWith("/admin/jobs")) {
    return "扫描任务";
  }
  if (pathname.startsWith("/admin/system")) {
    return "设备信息";
  }
  if (pathname.startsWith("/admin/settings")) {
    return "系统设置";
  }
  if (pathname.startsWith("/admin/users")) {
    return "用户管理";
  }
  return "图库";
}

function getSelectedKey(pathname: string): string {
  if (pathname.startsWith("/admin/map")) {
    return "/admin/map";
  }
  if (pathname.startsWith("/admin/jobs")) {
    return "/admin/jobs";
  }
  if (pathname.startsWith("/admin/system")) {
    return "/admin/system";
  }
  if (pathname.startsWith("/admin/settings")) {
    return "/admin/settings";
  }
  if (pathname.startsWith("/admin/users")) {
    return "/admin/users";
  }
  return "/admin/gallery";
}

export function AdminLayout() {
  const navigate = useNavigate();
  const location = useLocation();
  const [apiMessage, contextHolder] = message.useMessage();
  const [token, setToken] = useState(() => localStorage.getItem(TOKEN_KEY));

  const logout = useCallback(() => {
    localStorage.removeItem(TOKEN_KEY);
    localStorage.removeItem(TOKEN_EXPIRE_KEY);
    setToken(null);
    navigate("/admin/login", { replace: true });
  }, [navigate]);

  const handleApiError = useCallback(
    (error: unknown, fallbackMessage: string) => {
      if (error instanceof AuthExpiredError) {
        apiMessage.warning("登录已过期，请重新登录");
        logout();
        return;
      }
      if (error instanceof Error) {
        apiMessage.error(error.message);
        return;
      }
      apiMessage.error(fallbackMessage);
    },
    [apiMessage, logout]
  );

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

  useEffect(() => {
    if (!meQuery.error) {
      return;
    }
    handleApiError(meQuery.error, "读取登录信息失败");
  }, [handleApiError, meQuery.error]);

  useEffect(() => {
    if (!meQuery.data?.is_admin && location.pathname.startsWith("/admin/users")) {
      navigate("/admin/gallery", { replace: true });
    }
  }, [location.pathname, meQuery.data?.is_admin, navigate]);

  const navItems = useMemo<AdminNavItem[]>(() => {
    const items: AdminNavItem[] = [
      { key: "/admin/gallery", label: "图库", icon: <PictureOutlined /> },
      { key: "/admin/map", label: "地图", icon: <EnvironmentOutlined /> },
      { key: "/admin/jobs", label: "扫描任务", icon: <UnorderedListOutlined /> },
      { key: "/admin/system", label: "设备信息", icon: <HddOutlined /> },
      { key: "/admin/settings", label: "系统设置", icon: <SettingOutlined /> },
    ];
    if (meQuery.data?.is_admin) {
      items.push({ key: "/admin/users", label: "用户管理", icon: <TeamOutlined /> });
    }
    return items;
  }, [meQuery.data?.is_admin]);

  if (!token) {
    return <Navigate to="/admin/login" replace />;
  }

  if (meQuery.isLoading || !meQuery.data) {
    if (meQuery.error) {
      return (
        <div className="admin-loading">
          {contextHolder}
          <Space direction="vertical" size="middle" className="admin-error-panel">
            <Alert
              type="error"
              showIcon
              message={meQuery.error instanceof Error ? meQuery.error.message : "读取用户信息失败"}
            />
            <Space>
              <Button onClick={() => void meQuery.refetch()}>重试</Button>
              <Button onClick={logout}>退出登录</Button>
            </Space>
          </Space>
        </div>
      );
    }

    return (
      <div className="admin-loading">
        {contextHolder}
        <Spin tip="正在加载管理后台..." />
      </div>
    );
  }

  return (
    <Layout className="admin-shell">
      {contextHolder}
      <Sider
        width={246}
        className="admin-sider"
        breakpoint="lg"
        collapsedWidth={72}
      >
        <div className="admin-brand">
          <AppstoreOutlined />
          <span>Photo Admin</span>
        </div>
        <Menu
          mode="inline"
          selectedKeys={[getSelectedKey(location.pathname)]}
          className="admin-menu"
          items={navItems.map((item) => ({
            key: item.key,
            icon: item.icon,
            label: item.label,
            onClick: () => navigate(item.key),
          }))}
        />
      </Sider>

      <Layout className="admin-main">
        <Header className="admin-topbar">
          <div className="admin-topbar-left">
            <Typography.Title level={4}>{getPageTitle(location.pathname)}</Typography.Title>
          </div>
          <Space>
            <Tag color="blue">{meQuery.data.username}</Tag>
            {meQuery.data.is_admin && <Tag color="gold">管理员</Tag>}
            <Button icon={<ReloadOutlined />} onClick={() => window.location.reload()}>
              刷新页面
            </Button>
            <Button icon={<LogoutOutlined />} onClick={logout}>
              退出
            </Button>
          </Space>
        </Header>

        <Content className="admin-content">
          <Outlet
            context={{
              token,
              me: meQuery.data,
              handleApiError,
            }}
          />
        </Content>
      </Layout>
    </Layout>
  );
}
