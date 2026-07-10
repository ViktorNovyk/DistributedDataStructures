package com.example.ds.btree.debug;

import com.example.ds.btree.BTreeOptions;
import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.node.Node;
import com.example.ds.btree.page.FreeListPage;
import com.example.ds.btree.page.Header;
import com.example.ds.btree.page.PageStore;
import com.example.ds.btree.page.PageType;
import com.example.ds.btree.serde.FreeListCodec;
import com.example.ds.btree.serde.NodeCodec;
import com.example.ds.btree.serde.SizeEstimator;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class BTreeInspector {
  private final PageStore pageStore;
  private final BTreeOptions options;
  private final NodeCodec nodeCodec = new NodeCodec();
  private final FreeListCodec freeListCodec = new FreeListCodec();
  private final SizeEstimator sizeEstimator = new SizeEstimator();

  public BTreeInspector(PageStore pageStore, BTreeOptions options) {
    this.pageStore = pageStore;
    this.options = options;
  }

  public BTreeSnapshot inspect() {
    Header header = pageStore.readHeader();
    Set<Long> reachablePageIds = new HashSet<>();
    Set<Long> freePageIds = new HashSet<>();
    Set<Long> freeListPageIds = new HashSet<>();
    List<BTreeSnapshot.EdgeView> edges = new ArrayList<>();

    collectReachable(header.rootPageId(), reachablePageIds, edges);
    collectFreeList(header.freeListHead(), freeListPageIds, freePageIds, edges);

    List<BTreeSnapshot.PageView> pages = new ArrayList<>();
    for (long pageId = 0; pageId < header.filePageCount(); pageId++) {
      pages.add(decodePage(pageId, header, reachablePageIds, freePageIds, freeListPageIds));
    }

    return new BTreeSnapshot(
        new BTreeSnapshot.HeaderView(
            header.rootPageId(), header.freeListHead(), header.filePageCount(), header.pageSize()),
        pages,
        List.copyOf(edges),
        sorted(reachablePageIds),
        sorted(freePageIds));
  }

  private void collectReachable(
      long pageId, Set<Long> reachablePageIds, List<BTreeSnapshot.EdgeView> edges) {
    if (!reachablePageIds.add(pageId)) {
      return;
    }
    Node node = nodeCodec.decode(pageStore.readPage(pageId), options, pageId);
    if (node instanceof InternalNode internalNode) {
      List<Long> children = internalNode.childPageIds();
      List<byte[]> keys = internalNode.keys();
      for (int i = 0; i < children.size(); i++) {
        long childPageId = children.get(i);
        edges.add(new BTreeSnapshot.EdgeView(pageId, childPageId, childLabel(i, keys), "tree"));
        collectReachable(childPageId, reachablePageIds, edges);
      }
    }
  }

  private void collectFreeList(
      long headPageId,
      Set<Long> freeListPageIds,
      Set<Long> freePageIds,
      List<BTreeSnapshot.EdgeView> edges) {
    long pageId = headPageId;
    while (pageId != options.nullPageId() && freeListPageIds.add(pageId)) {
      FreeListPage freeListPage =
          freeListCodec.decode(pageStore.readPage(pageId), options, pageId);
      freePageIds.addAll(freeListPage.freePageIds());
      if (freeListPage.nextPageId() != options.nullPageId()) {
        edges.add(new BTreeSnapshot.EdgeView(pageId, freeListPage.nextPageId(), "next", "free-list"));
      }
      pageId = freeListPage.nextPageId();
    }
  }

  private BTreeSnapshot.PageView decodePage(
      long pageId,
      Header header,
      Set<Long> reachablePageIds,
      Set<Long> freePageIds,
      Set<Long> freeListPageIds) {
    boolean root = pageId == header.rootPageId();
    boolean reachable = reachablePageIds.contains(pageId);
    boolean free = freePageIds.contains(pageId);

    if (pageId == 0) {
      return new BTreeSnapshot.PageView(
          pageId,
          "HEADER",
          true,
          true,
          false,
          List.of(),
          List.of(),
          List.of(),
          null,
          null,
          null,
          List.of(),
          null);
    }
    if (free) {
      return new BTreeSnapshot.PageView(
          pageId,
          "FREE_PAGE",
          false,
          false,
          true,
          List.of(),
          List.of(),
          List.of(),
          null,
          null,
          null,
          List.of(),
          null);
    }

    ByteBuffer page = pageStore.readPage(pageId);
    try {
      PageType pageType = PageType.fromMarker(page.get(0));
      return switch (pageType) {
        case LEAF -> leafView(pageId, root, reachable);
        case INTERNAL -> internalView(pageId, root, reachable);
        case FREE_LIST -> freeListView(pageId, root, reachable, freeListPageIds.contains(pageId));
        case HEADER -> new BTreeSnapshot.PageView(
            pageId, "CORRUPT", root, reachable, false, List.of(), List.of(), List.of(), null, null, null, List.of(),
            "Header marker outside page 0");
      };
    } catch (RuntimeException e) {
      return new BTreeSnapshot.PageView(
          pageId, "CORRUPT", root, reachable, false, List.of(), List.of(), List.of(), null, null, null, List.of(),
          e.getMessage());
    }
  }

  private BTreeSnapshot.PageView leafView(long pageId, boolean root, boolean reachable) {
    LeafNode leafNode = (LeafNode) nodeCodec.decode(pageStore.readPage(pageId), options, pageId);
    List<BTreeSnapshot.EntryView> entries = new ArrayList<>();
    List<byte[]> keys = leafNode.keys();
    List<byte[]> values = leafNode.values();
    for (int i = 0; i < keys.size(); i++) {
      entries.add(new BTreeSnapshot.EntryView(display(keys.get(i)), display(values.get(i))));
    }
    int occupiedBytes = sizeEstimator.leafSize(leafNode);
    return new BTreeSnapshot.PageView(
        pageId,
        "LEAF",
        root,
        reachable,
        false,
        displayList(keys),
        entries,
        List.of(),
        null,
        occupiedBytes,
        options.pageSize() - occupiedBytes,
        List.of(),
        null);
  }

  private BTreeSnapshot.PageView internalView(long pageId, boolean root, boolean reachable) {
    InternalNode internalNode =
        (InternalNode) nodeCodec.decode(pageStore.readPage(pageId), options, pageId);
    int occupiedBytes = sizeEstimator.internalSize(internalNode);
    return new BTreeSnapshot.PageView(
        pageId,
        "INTERNAL",
        root,
        reachable,
        false,
        displayList(internalNode.keys()),
        List.of(),
        internalNode.childPageIds(),
        null,
        occupiedBytes,
        options.pageSize() - occupiedBytes,
        List.of(),
        null);
  }

  private BTreeSnapshot.PageView freeListView(
      long pageId, boolean root, boolean reachable, boolean inFreeListChain) {
    FreeListPage freeListPage = freeListCodec.decode(pageStore.readPage(pageId), options, pageId);
    return new BTreeSnapshot.PageView(
        pageId,
        inFreeListChain ? "FREE_LIST" : "ORPHAN_FREE_LIST",
        root,
        reachable,
        false,
        List.of(),
        List.of(),
        List.of(),
        freeListPage.nextPageId(),
        null,
        null,
        freeListPage.freePageIds(),
        null);
  }

  private static String childLabel(int childIndex, List<byte[]> keys) {
    if (keys.isEmpty()) {
      return "child";
    }
    if (childIndex == 0) {
      return "< " + display(keys.getFirst());
    }
    if (childIndex == keys.size()) {
      return ">= " + display(keys.getLast());
    }
    return display(keys.get(childIndex - 1)) + ".." + display(keys.get(childIndex));
  }

  private static List<String> displayList(List<byte[]> values) {
    return values.stream().map(BTreeInspector::display).toList();
  }

  private static String display(byte[] value) {
    String text = new String(value, StandardCharsets.UTF_8);
    if (value.length == 0 || text.chars().allMatch(ch -> ch >= 32 && ch < 127)) {
      return text;
    }
    return "base64:" + Base64.getEncoder().encodeToString(value);
  }

  private static List<Long> sorted(Set<Long> values) {
    return values.stream().sorted().toList();
  }
}
