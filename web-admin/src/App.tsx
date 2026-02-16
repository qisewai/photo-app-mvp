import { Navigate, Route, BrowserRouter, Routes } from "react-router-dom";

import { GalleryPage } from "./pages/GalleryPage";
import { LoginPage } from "./pages/LoginPage";

export default function App() {
  return (
    <BrowserRouter>
      <Routes>
        <Route path="/admin/login" element={<LoginPage />} />
        <Route path="/admin/gallery" element={<GalleryPage />} />
        <Route path="/admin" element={<Navigate to="/admin/gallery" replace />} />
        <Route path="/" element={<Navigate to="/admin/gallery" replace />} />
        <Route path="*" element={<Navigate to="/admin/gallery" replace />} />
      </Routes>
    </BrowserRouter>
  );
}
