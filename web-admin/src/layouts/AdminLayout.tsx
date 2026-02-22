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
  MenuFoldOutlined,
  MenuUnfoldOutlined,
} from "@ant-design/icons";
import { Alert, Button, Layout, Menu, Space, Spin, Tag, Typography, message } from "antd";
import { useCallback, useEffect, useMemo, useState, type ReactNode } from "react";
import { Navigate, Outlet, useLocation, useNavigate, Link } from "react-router-dom";

import { AuthExpiredError } from "../api/client";
import { adminMe } from "../api/photoApi";
import { TOKEN_EXPIRE_KEY, TOKEN_KEY } from "../constants/auth";

const { Sider, Header, Content } = Layout;
const { Title } = Typography;

interface AdminNavItem {
  key: string;
  label: string;
  icon: ReactNode;
  badge?: number;
}

function getPageTitle(pathname: string): string {
  if (pathname.startsWith("/admin/map")) {
    return "地图浏览";
  }
  if (pathname.startsWith("/admin/system")) {
    return "系统监控";
  }
  if (pathname.startsWith("/admin/settings")) {
    return "系统设置";
  }
  if (pathname.startsWith("/admin/users")) {
    return "用户管理";
  }
  return "照片图库";
}

function getSelectedKey(pathname: string): string {
  if (pathname.startsWith("/admin/map")) {
    return "/admin/map";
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

function getBreadcrumbItems(pathname: string): Array<{ label: string; path?: string }> {
  const items: Array<{ label: string; path?: string }> = [{ label: "首页", path: "/admin/gallery" }];
  
  if (pathname.startsWith("/admin/map")) {
    items.push({ label: "地图浏览" });
  } else if (pathname.startsWith("/admin/system")) {
    items.push({ label: "系统监控" });
  } else if (pathname.startsWith("/admin/settings")) {
    items.push({ label: "系统设置" });
  } else if (pathname.startsWith("/admin/users")) {
    items.push({ label: "用户管理" });
  } else if (pathname.startsWith("/admin/gallery")) {
    items.push({ label: "照片图库" });
  }
  
  return items;
}

export function AdminLayout() {
  const navigate = useNavigate();
  const location = useLocation();
  const [apiMessage, contextHolder] = message.useMessage();
  const [token, setToken] = useState(() => localStorage.getItem(TOKEN_KEY));
  const [collapsed, setCollapsed] = useState(false);

  // Check for mobile viewport
  useEffect(() => {
    const checkMobile = () => {
      if (window.innerWidth <= 992) {
        setCollapsed(true);
      }
    };
    checkMobile();
    window.addEventListener("resize", checkMobile);
    return () => window.removeEventListener("resize", checkMobile);
  }, []);

  const logout = useCallback(() => {
    localStorage.removeItem(TOKEN_KEY);
    localStorage.removeItem(TOKEN_EXPIRE_KEY);
    setToken(null);
    navigate("/admin/login", { replace: true });
    apiMessage.success("已安全退出登录");
  }, [navigate, apiMessage]);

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
      { key: "/admin/gallery", label: "照片图库", icon: <PictureOutlined /> },
      { key: "/admin/map", label: "地图浏览", icon: <EnvironmentOutlined /> },
      { key: "/admin/system", label: "系统监控", icon: <HddOutlined /> },
      { key: "/admin/settings", label: "系统设置", icon: <SettingOutlined /> },
    ];
    if (meQuery.data?.is_admin) {
      items.push({ key: "/admin/users", label: "用户管理", icon: <TeamOutlined /> });
    }
    return items;
  }, [meQuery.data?.is_admin]);

  const breadcrumbItems = useMemo(() => getBreadcrumbItems(location.pathname), [location.pathname]);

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
        <Spin tip="正在加载管理后台..." size="large" />
      </div>
    );
  }

  return (
    <Layout className="admin-shell">
      {contextHolder}
      <Sider
        width={256}
        className="admin-sider"
        breakpoint="lg"
        collapsedWidth={72}
        collapsed={collapsed}
        onCollapse={setCollapsed}
        trigger={null}
      >
        <div className="admin-brand">
          <AppstoreOutlined />
          {!collapsed && <span>Photo Admin</span>}
        </div>
        <Menu
          mode="inline"
          selectedKeys={[getSelectedKey(location.pathname)]}
          className="admin-menu"
          inlineCollapsed={collapsed}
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
            <Button
              type="text"
              icon={collapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
              onClick={() => setCollapsed(!collapsed)}
              style={{ fontSize: 16, width: 40, height: 40, padding: 0 }}
            />
            <div>
              <Title level={4} style={{ margin: 0, fontSize: 18 }}>
                {getPageTitle(location.pathname)}
              </Title>
              <div className="admin-breadcrumb">
                {breadcrumbItems.map((item, index) => (
                  <span key={index}>
                    {index > 0 && <span className="admin-breadcrumb-separator">/</span>}
                    {item.path ? (
                      <Link to={item.path} style={{ color: "var(--primary)" }}>
                        {item.label}
                      </Link>
                    ) : (
                      <span style={{ color: "var(--text-sub)" }}>{item.label}</span>
                    )}
                  </span>
                ))}
              </div>
            </div>
          </div>
          <Space size={12}>
            <Tag color="blue" style={{ borderRadius: 999, padding: "4px 12px" }}>
              {meQuery.data.username}
            </Tag>
            {meQuery.data.is_admin && (
              <Tag color="gold" style={{ borderRadius: 999, padding: "4px 12px" }}>
                管理员
              </Tag>
            )}
            <Button
              icon={<ReloadOutlined />}
              onClick={() => window.location.reload()}
              style={{ borderRadius: 8 }}
            >
              刷新
            </Button>
            <Button
              icon={<LogoutOutlined />}
              onClick={logout}
              style={{ borderRadius: 8 }}
            >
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
