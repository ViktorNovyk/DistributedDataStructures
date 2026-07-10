package com.example.ds.btree.debug;

import java.util.List;

public record BTreeSnapshot(
    HeaderView header, List<PageView> pages, List<EdgeView> edges, List<Long> reachablePageIds,
    List<Long> freePageIds) {
  public record HeaderView(long rootPageId, long freeListHead, long filePageCount, int pageSize) {}

  public record PageView(
      long id,
      String kind,
      boolean root,
      boolean reachable,
      boolean free,
      List<String> keys,
      List<EntryView> entries,
      List<Long> children,
      Long nextPageId,
      Integer occupiedBytes,
      Integer availableBytes,
      List<Long> freePageIds,
      String error) {}

  public record EntryView(String key, String value) {}

  public record EdgeView(long from, long to, String label, String kind) {}
}
