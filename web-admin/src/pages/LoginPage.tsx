import { Button, Card, Form, Input, Typography, message } from "antd";
import { LockOutlined, UserOutlined } from "@ant-design/icons";
import { useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";

import { adminLogin } from "../api/photoApi";

const TOKEN_KEY = "photo_admin_token";
const TOKEN_EXPIRE_KEY = "photo_admin_token_expires_at";

export function LoginPage() {
  const navigate = useNavigate();
  const [submitting, setSubmitting] = useState(false);
  const [apiMessage, contextHolder] = message.useMessage();

  useEffect(() => {
    const token = localStorage.getItem(TOKEN_KEY);
    if (token) {
      navigate("/admin/gallery", { replace: true });
    }
  }, [navigate]);

  return (
    <div className="login-page">
      {contextHolder}
      <Card className="login-card" bordered={false}>
        <Typography.Title level={3} className="login-title">
          照片管理后台
        </Typography.Title>
        <Typography.Paragraph className="login-subtitle">
          使用管理员账号登录后，可扫描目录并浏览图片墙。
        </Typography.Paragraph>

        <Form
          layout="vertical"
          requiredMark={false}
          onFinish={async (values: { username: string; password: string }) => {
            try {
              setSubmitting(true);
              const result = await adminLogin({
                username: values.username,
                password: values.password,
              });

              localStorage.setItem(TOKEN_KEY, result.token);
              localStorage.setItem(TOKEN_EXPIRE_KEY, String(result.expires_at));
              apiMessage.success("登录成功");
              navigate("/admin/gallery", { replace: true });
            } catch (error) {
              const messageText = error instanceof Error ? error.message : "登录失败";
              apiMessage.error(messageText);
            } finally {
              setSubmitting(false);
            }
          }}
          initialValues={{ username: "admin", password: "" }}
        >
          <Form.Item label="用户名" name="username" rules={[{ required: true, message: "请输入用户名" }]}>
            <Input size="large" prefix={<UserOutlined />} placeholder="请输入管理员用户名" />
          </Form.Item>

          <Form.Item label="密码" name="password" rules={[{ required: true, message: "请输入密码" }]}>
            <Input.Password size="large" prefix={<LockOutlined />} placeholder="请输入管理员密码" />
          </Form.Item>

          <Button htmlType="submit" type="primary" size="large" block loading={submitting}>
            登录
          </Button>
        </Form>
      </Card>
    </div>
  );
}
