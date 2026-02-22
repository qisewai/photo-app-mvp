import { useQuery } from "@tanstack/react-query";
import { Alert, Badge, Button, Card, Spin, Tag, Tooltip, Empty, Space, message } from "antd";
import {
  EnvironmentOutlined,
  ReloadOutlined,
  PictureOutlined,
  ClusterOutlined,
  HeatMapOutlined,
  AimOutlined,
  ExclamationCircleOutlined,
} from "@ant-design/icons";
import maplibregl, { type GeoJSONSource, type StyleSpecification } from "maplibre-gl";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";

import { fetchAdminMapPhotos } from "../api/photoApi";
import { PhotoViewer } from "../components/PhotoViewer";
import { useAdminOutletContext } from "../layouts/adminContext";
import type { GeoPhotoItem, PhotoItem } from "../types";

const MAP_SOURCE_ID = "photos-source";
const MAP_HEAT_SOURCE_ID = "photos-heat-source";
const LAYER_HEAT = "photos-heat";
const LAYER_CLUSTER = "photos-cluster";
const LAYER_CLUSTER_COUNT = "photos-cluster-count";
const LAYER_POINT = "photos-point";
const CLUSTER_MAX_ZOOM = 12;
const MAP_FETCH_LIMIT = 2000;
const VIEWPORT_DEBOUNCE_MS = 300;

const OSM_STYLE: StyleSpecification = {
  version: 8,
  sources: {
    osm: {
      type: "raster",
      tiles: ["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],
      tileSize: 256,
      attribution: "© OpenStreetMap contributors",
    },
  },
  layers: [
    {
      id: "osm",
      type: "raster",
      source: "osm",
    },
  ],
};

interface MapViewport {
  minLng: number;
  minLat: number;
  maxLng: number;
  maxLat: number;
  zoom: number;
}

interface ViewerState {
  open: boolean;
  index: number;
  photos: PhotoItem[];
}

function toPhotoItem(item: GeoPhotoItem): PhotoItem {
  return {
    id: item.id,
    file_name: item.file_name,
    file_size: item.file_size,
    modified_ts: item.modified_ts,
    path: item.path,
    media_type: item.media_type,
    duration_ms: item.duration_ms,
    width: item.width,
    height: item.height,
    tags: item.tags ?? [],
    location_label: item.location_label ?? null,
  };
}

function buildGeoJson(items: GeoPhotoItem[]) {
  return {
    type: "FeatureCollection" as const,
    features: items.map((item) => ({
      type: "Feature" as const,
      geometry: {
        type: "Point" as const,
        coordinates: [item.longitude, item.latitude] as [number, number],
      },
      properties: {
        id: item.id,
      },
    })),
  };
}

function isSameIdSet(next: Set<number>, prev: Set<number>): boolean {
  if (next.size !== prev.size) {
    return false;
  }
  for (const id of next) {
    if (!prev.has(id)) {
      return false;
    }
  }
  return true;
}

export function MapPage() {
  const { token, handleApiError } = useAdminOutletContext();
  const mapContainerRef = useRef<HTMLDivElement | null>(null);
  const mapRef = useRef<maplibregl.Map | null>(null);
  const markerRefs = useRef<Map<number, maplibregl.Marker>>(new Map());
  const viewportTimerRef = useRef<number | null>(null);
  const geoItemsRef = useRef<GeoPhotoItem[]>([]);
  const thumbItemsRef = useRef<GeoPhotoItem[]>([]);

  const [mapReady, setMapReady] = useState(false);
  const [viewport, setViewport] = useState<MapViewport | null>(null);
  const [singlePointPhotoIds, setSinglePointPhotoIds] = useState<Set<number>>(new Set());
  const [viewer, setViewer] = useState<ViewerState>({
    open: false,
    index: 0,
    photos: [],
  });
  const [showHeatmap, setShowHeatmap] = useState(true);

  const buildPreviewUrl = useCallback(
    (path: string, size: "thumb" | "viewer" = "viewer") => {
      const params = new URLSearchParams({ path, token, size });
      return `/api/v1/admin/preview?${params.toString()}`;
    },
    [token]
  );

  const buildRawUrl = useCallback(
    (path: string) => {
      const params = new URLSearchParams({ path, token });
      return `/api/v1/admin/raw?${params.toString()}`;
    },
    [token]
  );

  const clearThumbnailMarkers = useCallback(() => {
    for (const marker of markerRefs.current.values()) {
      marker.remove();
    }
    markerRefs.current.clear();
  }, []);

  const openViewerFromGeoItems = useCallback((items: GeoPhotoItem[], photoId: number) => {
    if (items.length === 0) {
      return;
    }
    const index = items.findIndex((item) => item.id === photoId);
    if (index < 0) {
      return;
    }
    setViewer({
      open: true,
      index,
      photos: items.map(toPhotoItem),
    });
  }, []);

  const syncThumbnailMarkers = useCallback(
    (items: GeoPhotoItem[]) => {
      const map = mapRef.current;
      if (!map) {
        return;
      }

      const markerMap = markerRefs.current;
      const nextIds = new Set<number>(items.map((item) => item.id));

      // Remove markers not in viewport
      for (const [photoId, marker] of markerMap.entries()) {
        if (nextIds.has(photoId)) {
          continue;
        }
        marker.remove();
        markerMap.delete(photoId);
      }

      // Create/update markers incrementally
      for (const item of items) {
        const existing = markerMap.get(item.id);
        if (existing) {
          existing.setLngLat([item.longitude, item.latitude]);
          const button = existing.getElement() as HTMLButtonElement;
          button.title = item.file_name;
          button.dataset.path = item.path;
          const image = button.querySelector("img");
          if (image) {
            const nextSrc = buildPreviewUrl(item.path, "thumb");
            if (image.getAttribute("src") !== nextSrc) {
              image.setAttribute("src", nextSrc);
            }
          }
          continue;
        }

        const element = document.createElement("button");
        element.type = "button";
        element.className = "map-thumb-marker";
        element.title = item.file_name;
        element.dataset.path = item.path;

        const image = document.createElement("img");
        image.src = buildPreviewUrl(item.path, "thumb");
        image.alt = item.file_name;
        image.loading = "lazy";
        image.decoding = "async";
        element.appendChild(image);

        element.addEventListener("click", (event) => {
          event.preventDefault();
          event.stopPropagation();
          openViewerFromGeoItems(thumbItemsRef.current, item.id);
        });

        const marker = new maplibregl.Marker({
          element,
          anchor: "center",
        })
          .setLngLat([item.longitude, item.latitude])
          .addTo(map);
        markerMap.set(item.id, marker);
      }
    },
    [buildPreviewUrl, openViewerFromGeoItems]
  );

  const syncViewport = useCallback(() => {
    const map = mapRef.current;
    if (!map) {
      return;
    }
    const bounds = map.getBounds();
    let minLng = bounds.getWest();
    let maxLng = bounds.getEast();
    if (minLng > maxLng) {
      minLng = -180;
      maxLng = 180;
    }
    setViewport({
      minLng,
      minLat: bounds.getSouth(),
      maxLng,
      maxLat: bounds.getNorth(),
      zoom: map.getZoom(),
    });
  }, []);

  const syncSinglePointPhotoIds = useCallback(() => {
    const map = mapRef.current;
    if (!map || !map.isStyleLoaded()) {
      return;
    }
    const source = map.getSource(MAP_SOURCE_ID);
    if (!source) {
      return;
    }

    const nextIds = new Set<number>();
    const features = map.querySourceFeatures(MAP_SOURCE_ID);
    for (const feature of features) {
      const props = feature.properties as Record<string, unknown> | undefined;
      if (!props) {
        continue;
      }
      if (props.point_count !== undefined && props.point_count !== null) {
        continue;
      }
      const photoId = Number(props.id);
      if (Number.isFinite(photoId)) {
        nextIds.add(photoId);
      }
    }

    setSinglePointPhotoIds((prev) => (isSameIdSet(nextIds, prev) ? prev : nextIds));
  }, []);

  const scheduleViewportSync = useCallback(() => {
    if (viewportTimerRef.current !== null) {
      window.clearTimeout(viewportTimerRef.current);
    }
    viewportTimerRef.current = window.setTimeout(() => {
      syncViewport();
      syncSinglePointPhotoIds();
      viewportTimerRef.current = null;
    }, VIEWPORT_DEBOUNCE_MS);
  }, [syncSinglePointPhotoIds, syncViewport]);

  useEffect(() => {
    const container = mapContainerRef.current;
    if (!container || mapRef.current) {
      return;
    }

    const map = new maplibregl.Map({
      container,
      style: OSM_STYLE,
      center: [104, 35],
      zoom: 3,
    });
    mapRef.current = map;
    map.addControl(new maplibregl.NavigationControl({ showCompass: false }), "top-right");

    map.on("load", () => {
      if (!map.getSource(MAP_SOURCE_ID)) {
        map.addSource(MAP_SOURCE_ID, {
          type: "geojson",
          data: buildGeoJson([]),
          cluster: true,
          clusterRadius: 52,
          clusterMaxZoom: CLUSTER_MAX_ZOOM,
        });
      }
      if (!map.getSource(MAP_HEAT_SOURCE_ID)) {
        map.addSource(MAP_HEAT_SOURCE_ID, {
          type: "geojson",
          data: buildGeoJson([]),
        });
      }

      map.addLayer({
        id: LAYER_HEAT,
        type: "heatmap",
        source: MAP_HEAT_SOURCE_ID,
        maxzoom: 9,
        paint: {
          "heatmap-weight": 1,
          "heatmap-intensity": ["interpolate", ["linear"], ["zoom"], 2, 0.4, 9, 1.4],
          "heatmap-color": [
            "interpolate",
            ["linear"],
            ["heatmap-density"],
            0,
            "rgba(37,99,235,0.08)",
            0.2,
            "rgba(59,130,246,0.24)",
            0.4,
            "rgba(56,189,248,0.42)",
            0.6,
            "rgba(22,163,74,0.52)",
            0.8,
            "rgba(234,179,8,0.68)",
            1,
            "rgba(239,68,68,0.78)",
          ],
          "heatmap-radius": ["interpolate", ["linear"], ["zoom"], 2, 12, 9, 34],
          "heatmap-opacity": ["interpolate", ["linear"], ["zoom"], 2, 0.9, 9, 0.15],
        },
      } as any);

      map.addLayer({
        id: LAYER_CLUSTER,
        type: "circle",
        source: MAP_SOURCE_ID,
        filter: ["has", "point_count"],
        paint: {
          "circle-color": [
            "step",
            ["get", "point_count"],
            "#93c5fd",
            20,
            "#60a5fa",
            80,
            "#2563eb",
          ],
          "circle-radius": ["step", ["get", "point_count"], 16, 20, 22, 80, 30],
          "circle-opacity": 0.85,
        },
      } as any);

      map.addLayer({
        id: LAYER_CLUSTER_COUNT,
        type: "symbol",
        source: MAP_SOURCE_ID,
        filter: ["has", "point_count"],
        layout: {
          "text-field": ["get", "point_count_abbreviated"],
          "text-size": 12,
        },
        paint: {
          "text-color": "#0f172a",
        },
      } as any);

      map.addLayer({
        id: LAYER_POINT,
        type: "circle",
        source: MAP_SOURCE_ID,
        filter: ["!", ["has", "point_count"]],
        paint: {
          "circle-color": "#1d4ed8",
          "circle-radius": 5,
          "circle-stroke-color": "#ffffff",
          "circle-stroke-width": 1.5,
          "circle-opacity": 0.9,
        },
      } as any);

      map.on("click", LAYER_CLUSTER, (event) => {
        const feature = map.queryRenderedFeatures(event.point, { layers: [LAYER_CLUSTER] })[0];
        if (!feature) {
          return;
        }
        const rawClusterId = feature.properties?.cluster_id;
        const clusterId = Number(rawClusterId);
        if (!Number.isFinite(clusterId)) {
          return;
        }

        const source = map.getSource(MAP_SOURCE_ID);
        if (!source) {
          return;
        }
        const geoSource = source as GeoJSONSource;
        geoSource.getClusterExpansionZoom(clusterId).then((zoom) => {
          const point = (feature.geometry as GeoJSON.Point).coordinates;
          const lng = point[0];
          const lat = point[1];
          if (typeof lng !== "number" || typeof lat !== "number") {
            return;
          }
          map.easeTo({
            center: [lng, lat],
            zoom,
          });
        });
      });

      map.on("click", LAYER_POINT, (event) => {
        const feature = map.queryRenderedFeatures(event.point, { layers: [LAYER_POINT] })[0];
        if (!feature) {
          return;
        }
        const photoId = Number(feature.properties?.id);
        if (!Number.isFinite(photoId)) {
          return;
        }
        openViewerFromGeoItems(geoItemsRef.current, photoId);
      });

      map.on("mouseenter", LAYER_CLUSTER, () => {
        map.getCanvas().style.cursor = "pointer";
      });
      map.on("mouseleave", LAYER_CLUSTER, () => {
        map.getCanvas().style.cursor = "";
      });
      map.on("mouseenter", LAYER_POINT, () => {
        map.getCanvas().style.cursor = "pointer";
      });
      map.on("mouseleave", LAYER_POINT, () => {
        map.getCanvas().style.cursor = "";
      });

      setMapReady(true);
      syncViewport();
      syncSinglePointPhotoIds();
    });

    map.on("moveend", scheduleViewportSync);
    map.on("zoomend", scheduleViewportSync);

    return () => {
      if (viewportTimerRef.current !== null) {
        window.clearTimeout(viewportTimerRef.current);
        viewportTimerRef.current = null;
      }
      clearThumbnailMarkers();
      map.remove();
      mapRef.current = null;
      setMapReady(false);
    };
  }, [clearThumbnailMarkers, openViewerFromGeoItems, scheduleViewportSync, syncSinglePointPhotoIds, syncViewport]);

  const viewportKey = useMemo(() => {
    if (!viewport) {
      return "none";
    }
    return [
      viewport.minLng.toFixed(4),
      viewport.minLat.toFixed(4),
      viewport.maxLng.toFixed(4),
      viewport.maxLat.toFixed(4),
      viewport.zoom.toFixed(2),
    ].join(",");
  }, [viewport]);

  const mapQuery = useQuery({
    queryKey: ["adminMapPhotos", token, viewportKey],
    enabled: Boolean(token) && Boolean(viewport) && mapReady,
    placeholderData: (previousData) => previousData,
    queryFn: async () => {
      if (!viewport) {
        throw new Error("地图范围未准备好");
      }
      return fetchAdminMapPhotos(token, {
        minLng: viewport.minLng,
        minLat: viewport.minLat,
        maxLng: viewport.maxLng,
        maxLat: viewport.maxLat,
        limit: MAP_FETCH_LIMIT,
        zoom: viewport.zoom,
      });
    },
    retry: 1,
  });

  useEffect(() => {
    if (!mapQuery.error) {
      return;
    }
    handleApiError(mapQuery.error, "加载地图照片失败");
  }, [handleApiError, mapQuery.error]);

  const geoItems = mapQuery.data?.items ?? [];
  useEffect(() => {
    geoItemsRef.current = geoItems;
  }, [geoItems]);

  const geoJson = useMemo(() => buildGeoJson(geoItems), [geoItems]);

  useEffect(() => {
    if (!mapReady) {
      return;
    }
    const map = mapRef.current;
    if (!map) {
      return;
    }

    const source = map.getSource(MAP_SOURCE_ID);
    if (source) {
      (source as GeoJSONSource).setData(geoJson as GeoJSON.FeatureCollection);
    }
    const heatSource = map.getSource(MAP_HEAT_SOURCE_ID);
    if (heatSource) {
      (heatSource as GeoJSONSource).setData(geoJson as GeoJSON.FeatureCollection);
    }
    window.requestAnimationFrame(() => {
      syncSinglePointPhotoIds();
    });
  }, [geoJson, mapReady, syncSinglePointPhotoIds]);

  const currentZoom = viewport?.zoom ?? 0;
  const inThumbMode = currentZoom > CLUSTER_MAX_ZOOM;
  const hasSinglePointThumbs = singlePointPhotoIds.size > 0;
  const shouldShowThumbMarkers = inThumbMode || hasSinglePointThumbs;

  const thumbItems = useMemo(() => {
    if (inThumbMode) {
      return geoItems;
    }
    if (!hasSinglePointThumbs) {
      return [] as GeoPhotoItem[];
    }
    return geoItems.filter((item) => singlePointPhotoIds.has(item.id));
  }, [geoItems, hasSinglePointThumbs, inThumbMode, singlePointPhotoIds]);

  useEffect(() => {
    thumbItemsRef.current = thumbItems;
  }, [thumbItems]);

  useEffect(() => {
    const map = mapRef.current;
    if (!mapReady || !map) {
      return;
    }
    const hidePointLayer = shouldShowThumbMarkers;
    if (map.getLayer(LAYER_POINT)) {
      map.setLayoutProperty(LAYER_POINT, "visibility", hidePointLayer ? "none" : "visible");
    }
  }, [mapReady, shouldShowThumbMarkers]);

  useEffect(() => {
    const map = mapRef.current;
    if (!mapReady || !map) {
      return;
    }
    if (thumbItems.length === 0) {
      clearThumbnailMarkers();
      return;
    }
    syncThumbnailMarkers(thumbItems);
  }, [clearThumbnailMarkers, mapReady, syncThumbnailMarkers, thumbItems]);

  useEffect(() => {
    const map = mapRef.current;
    if (!mapReady || !map) {
      return;
    }
    if (map.getLayer(LAYER_HEAT)) {
      map.setLayoutProperty(LAYER_HEAT, "visibility", showHeatmap ? "visible" : "none");
    }
  }, [mapReady, showHeatmap]);

  const handleResetView = () => {
    const map = mapRef.current;
    if (!map) return;
    map.flyTo({ center: [104, 35], zoom: 3 });
  };

  const handleLocateMe = () => {
    const map = mapRef.current;
    if (!map) return;
    if (navigator.geolocation) {
      navigator.geolocation.getCurrentPosition(
        (position) => {
          map.flyTo({
            center: [position.coords.longitude, position.coords.latitude],
            zoom: 12,
          });
        },
        () => {
          message.error("无法获取当前位置");
        }
      );
    }
  };

  return (
    <div className="admin-page-grid">
      <Card
        className="page-card map-page-card"
        bordered={false}
        title={
          <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <EnvironmentOutlined style={{ color: "var(--primary)" }} />
            <span>照片地图</span>
          </div>
        }
      >
        {/* Stats Bar */}
        <div
          style={{
            display: "flex",
            alignItems: "center",
            justifyContent: "space-between",
            flexWrap: "wrap",
            gap: 12,
            marginBottom: 16,
            padding: 12,
            background: "rgba(248, 250, 252, 0.8)",
            borderRadius: 12,
          }}
        >
          <Space size={16} wrap>
            <Badge
              count={mapQuery.data?.total_in_bbox ?? 0}
              style={{ backgroundColor: "#3b82f6" }}
              overflowCount={9999}
            >
              <Tag icon={<PictureOutlined />} color="blue">
                当前视野照片
              </Tag>
            </Badge>

            <Tag
              icon={inThumbMode ? <PictureOutlined /> : <ClusterOutlined />}
              color={inThumbMode ? "green" : "purple"}
            >
              {inThumbMode ? "缩略图模式" : "聚合模式"}
            </Tag>

            <Tag icon={<AimOutlined />} color="default">
              缩放: {currentZoom.toFixed(1)}
            </Tag>

            {mapQuery.data?.truncated && (
              <Tag icon={<ExclamationCircleOutlined />} color="warning">
                数据已截断
              </Tag>
            )}
          </Space>

          <Space>
            <Tooltip title="显示/隐藏热力图">
              <Button
                icon={<HeatMapOutlined />}
                type={showHeatmap ? "primary" : "default"}
                onClick={() => setShowHeatmap(!showHeatmap)}
              >
                热力图
              </Button>
            </Tooltip>
            <Tooltip title="定位到当前位置">
              <Button icon={<AimOutlined />} onClick={handleLocateMe}>
                定位
              </Button>
            </Tooltip>
            <Tooltip title="重置视图">
              <Button icon={<ReloadOutlined />} onClick={handleResetView}>
                重置
              </Button>
            </Tooltip>
          </Space>
        </div>

        {mapQuery.data?.truncated && (
          <Alert
            className="map-alert"
            type="warning"
            showIcon
            message="当前视野点位过多，结果已截断"
            description="可继续放大地图查看更精确结果"
            style={{ marginBottom: 16, borderRadius: 12 }}
          />
        )}

        <div className="map-canvas-wrap">
          <div ref={mapContainerRef} className="map-canvas" />
          {mapQuery.isFetching && (
            <div className="map-loading-mask">
              <Spin size="small" />
              <span>加载中...</span>
            </div>
          )}
        </div>

        {geoItems.length === 0 && !mapQuery.isFetching && (
          <Empty
            style={{ marginTop: 40 }}
            image={Empty.PRESENTED_IMAGE_SIMPLE}
            description="当前视野内没有带位置信息的照片"
          />
        )}
      </Card>

      <PhotoViewer
        open={viewer.open}
        index={viewer.index}
        photos={viewer.photos}
        buildPreviewUrl={buildPreviewUrl}
        buildRawUrl={buildRawUrl}
        onClose={() => setViewer((prev) => ({ ...prev, open: false }))}
        onChangeIndex={(next) => {
          const max = viewer.photos.length - 1;
          const clamped = Math.max(0, Math.min(max, next));
          setViewer((prev) => ({ ...prev, index: clamped }));
        }}
      />
    </div>
  );
}
