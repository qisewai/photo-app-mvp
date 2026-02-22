import { Button, Card, Form, Input, Typography, message } from "antd";
import { LockOutlined, UserOutlined, PictureOutlined, SafetyOutlined, CloudOutlined } from "@ant-design/icons";
import { useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";

import { adminLogin } from "../api/photoApi";
import { TOKEN_EXPIRE_KEY, TOKEN_KEY } from "../constants/auth";

const { Title, Paragraph, Text } = Typography;

interface LoginFormValues {
  username: string;
  password: string;
}

export function LoginPage() {
  const navigate = useNavigate();
  const [submitting, setSubmitting] = useState(false);
  const [apiMessage, contextHolder] = message.useMessage();
  const [form] = Form.useForm<LoginFormValues>();

  useEffect(() => {
    const token = localStorage.getItem(TOKEN_KEY);
    if (token) {
      navigate("/admin/gallery", { replace: true });
    }
  }, [navigate]);

  const handleSubmit = async (values: LoginFormValues) => {
    try {
      setSubmitting(true);
      const result = await adminLogin({
        username: values.username,
        password: values.password,
      });

      localStorage.setItem(TOKEN_KEY, result.token);
      localStorage.setItem(TOKEN_EXPIRE_KEY, String(result.expires_at));
      apiMessage.success("登录成功，欢迎回来！");
      navigate("/admin/gallery", { replace: true });
    } catch (error) {
      const messageText = error instanceof Error ? error.message : "登录失败";
      apiMessage.error(messageText);
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="login-page">
      {contextHolder}
      <Card className="login-card" bordered={false}>
        <div className="login-brand">
          <div className="login-brand-icon">
            <PictureOutlined />
          </div>
          <Title level={3} className="login-title">
            照片管理后台
          </Title>
          <Paragraph className="login-subtitle">
            安全、高效的照片管理与浏览平台
          </Paragraph>
        </div>

        <Form<LoginFormValues>
          form={form}
          layout="vertical"
          requiredMark={false}
          onFinish={handleSubmit}
          initialValues={{ username: "admin", password: "" }}
        >
          <Form.Item
            label="用户名"
            name="username"
            rules={[{ required: true, message: "请输入用户名" }]}
          >
            <Input
              size="large"
              prefix={<UserOutlined style={{ color: "var(--text-sub)" }} />}
              placeholder="请输入管理员用户名"
              autoComplete="username"
            />
          </Form.Item>

          <Form.Item
            label="密码"
            name="password"
            rules={[{ required: true, message: "请输入密码" }]}
          >
            <Input.Password
              size="large"
              prefix={<LockOutlined style={{ color: "var(--text-sub)" }} />}
              placeholder="请输入管理员密码"
              autoComplete="current-password"
            />
          </Form.Item>

          <Form.Item style={{ marginBottom: 0, marginTop: 24 }}>
            <Button
              htmlType="submit"
              type="primary"
              size="large"
              block
              loading={submitting}
            >
              {submitting ? "登录中..." : "安全登录"}
            </Button>
          </Form.Item>
        </Form>

        <div className="login-features">
          <div className="login-feature-item">
            <div className="login-feature-icon">
              <PictureOutlined />
            </div>
            <Text>照片管理</Text>
          </div>
          <div className="login-feature-item">
            <div className="login-feature-icon">
              <CloudOutlined />
            </div>
            <Text>云端同步</Text>
          </div>
          <div className="login-feature-item">
            <div className="login-feature-icon">
              <SafetyOutlined />
            </div>
            <Text>安全可靠</Text>
          </div>
        </div>
      </Card>
    </div>
  );
}
