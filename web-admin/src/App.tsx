import { Navigate, Route, BrowserRouter, Routes } from "react-router-dom";

import { AdminLayout } from "./layouts/AdminLayout";
import { GalleryPage } from "./pages/GalleryPage";
import { JobsPage } from "./pages/JobsPage";
import { LoginPage } from "./pages/LoginPage";
import { MapPage } from "./pages/MapPage";
import { SettingsPage } from "./pages/SettingsPage";
import { SystemInfoPage } from "./pages/SystemInfoPage";
import { UsersPage } from "./pages/UsersPage";

export default function App() {
  return (
    <BrowserRouter>
      <Routes>
        <Route path="/admin/login" element={<LoginPage />} />
        <Route path="/admin" element={<AdminLayout />}>
          <Route index element={<Navigate to="/admin/gallery" replace />} />
          <Route path="gallery" element={<GalleryPage />} />
          <Route path="map" element={<MapPage />} />
          <Route path="jobs" element={<JobsPage />} />
          <Route path="system" element={<SystemInfoPage />} />
          <Route path="settings" element={<SettingsPage />} />
          <Route path="users" element={<UsersPage />} />
        </Route>
        <Route path="/" element={<Navigate to="/admin/gallery" replace />} />
        <Route path="*" element={<Navigate to="/admin/gallery" replace />} />
      </Routes>
    </BrowserRouter>
  );
}
