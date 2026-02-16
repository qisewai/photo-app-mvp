import dayjs from "dayjs";
import isoWeek from "dayjs/plugin/isoWeek";

import type { PhotoGroup, PhotoGroupMode, PhotoItem } from "../types";

dayjs.extend(isoWeek);

function createGroupMeta(mode: PhotoGroupMode, item: PhotoItem): { key: string; label: string } {
  if (mode === "none") {
    return { key: "all", label: "全部图片" };
  }

  const time = dayjs.unix(item.modified_ts);

  if (mode === "day") {
    return {
      key: time.format("YYYY-MM-DD"),
      label: `${time.format("YYYY年MM月DD日")}`,
    };
  }

  if (mode === "week") {
    const weekNo = time.isoWeek();
    const start = time.startOf("isoWeek");
    return {
      key: `${time.isoWeekYear()}-W${String(weekNo).padStart(2, "0")}`,
      label: `${time.isoWeekYear()}年第${weekNo}周（${start.format("MM/DD")} 起）`,
    };
  }

  if (mode === "month") {
    return {
      key: time.format("YYYY-MM"),
      label: `${time.format("YYYY年MM月")}`,
    };
  }

  return {
    key: time.format("YYYY"),
    label: `${time.format("YYYY年")}`,
  };
}

export function buildPhotoGroups(items: PhotoItem[], mode: PhotoGroupMode): PhotoGroup[] {
  const map = new Map<string, PhotoGroup>();

  for (const item of items) {
    const meta = createGroupMeta(mode, item);
    if (!map.has(meta.key)) {
      map.set(meta.key, {
        key: meta.key,
        label: meta.label,
        items: [],
      });
    }
    map.get(meta.key)!.items.push(item);
  }

  return Array.from(map.values());
}

export function formatGroupLabel(mode: PhotoGroupMode, ts: number): string | null {
  if (mode === "none") {
    return null;
  }

  const time = dayjs.unix(ts);
  if (mode === "day") {
    return time.format("YYYY年MM月DD日");
  }

  if (mode === "week") {
    const weekNo = time.isoWeek();
    return `${time.isoWeekYear()}年第${weekNo}周`;
  }

  if (mode === "month") {
    return time.format("YYYY年MM月");
  }

  return time.format("YYYY年");
}

export function formatPhotoTime(ts: number): string {
  return dayjs.unix(ts).format("YYYY-MM-DD HH:mm");
}
