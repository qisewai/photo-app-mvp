import { useEffect, useRef } from "react";

interface InfiniteScrollOptions {
  enabled: boolean; // 是否启用加载监听
  onLoadMore: () => void; // 触发下一页加载的回调
  rootMargin?: string; // 提前触发的边距
}

export function useInfiniteScroll({
  enabled,
  onLoadMore,
  rootMargin = "320px",
}: InfiniteScrollOptions) {
  const sentinelRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    const target = sentinelRef.current;
    if (!enabled || !target) {
      return;
    }

    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting)) {
          onLoadMore();
        }
      },
      { root: null, rootMargin, threshold: 0 }
    );

    observer.observe(target);
    return () => observer.disconnect();
  }, [enabled, onLoadMore, rootMargin]);

  return sentinelRef;
}
