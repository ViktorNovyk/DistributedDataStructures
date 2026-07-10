package com.example.ds.btree.page;

import com.example.ds.btree.BTreeException;
import com.example.ds.btree.BTreeOptions;
import com.example.ds.btree.BTreePreconditions;
import com.example.ds.btree.serde.FreeListCodec;
import java.util.ArrayList;
import java.util.Objects;

public final class PageAllocator {
  private final PageStore pageStore;
  private final BTreeOptions options;
  private final FreeListCodec freeListCodec;

  public PageAllocator(PageStore pageStore, BTreeOptions options) {
    this(pageStore, options, new FreeListCodec());
  }

  PageAllocator(PageStore pageStore, BTreeOptions options, FreeListCodec freeListCodec) {
    this.pageStore = BTreePreconditions.requireNonNull(pageStore, "pageStore");
    this.options = BTreePreconditions.requireNonNull(options, "options");
    this.freeListCodec = BTreePreconditions.requireNonNull(freeListCodec, "freeListCodec");
  }

  public long allocatePage() {
    Header header = pageStore.readHeader();
    if (header.freeListHead() != options.nullPageId()) {
      Long reusedPageId = popFreePage(header);
      if (reusedPageId != null) {
        return reusedPageId;
      }
      header = pageStore.readHeader();
    }

    long pageId = header.filePageCount();
    long newPageCount = pageId + 1;

    pageStore.ensurePageCount(newPageCount);
    pageStore.writeHeader(
        new Header(header.rootPageId(), header.freeListHead(), newPageCount, header.pageSize()));

    return pageId;
  }

  public void releasePage(long pageId) {
    BTreePreconditions.requirePositive(pageId, "pageId");

    Header header = pageStore.readHeader();
    if (pageId >= header.filePageCount()) {
      throw new BTreeException(
          "Cannot release page "
              + pageId
              + " because current file page count is "
              + header.filePageCount());
    }

    if (header.freeListHead() == options.nullPageId()) {
      long freeListPageId = allocateMetadataPage(header);
      FreeListPage freeListPage =
          new FreeListPage(freeListPageId, options.nullPageId(), java.util.List.of(pageId));
      pageStore.writePage(freeListPageId, freeListCodec.encode(freeListPage, options));
      pageStore.writeHeader(
          new Header(
              header.rootPageId(), freeListPageId, freeListPageId + 1, header.pageSize()));
      return;
    }

    FreeListPage head =
        freeListCodec.decode(
            pageStore.readPage(header.freeListHead()), options, header.freeListHead());
    int maxFreePageIds = freeListCodec.maxFreePageIds(options.pageSize());
    if (head.freePageIds().size() < maxFreePageIds) {
      ArrayList<Long> freePageIds = new ArrayList<>(head.freePageIds());
      freePageIds.add(pageId);
      FreeListPage updatedHead =
          new FreeListPage(head.pageId(), head.nextPageId(), freePageIds);
      pageStore.writePage(head.pageId(), freeListCodec.encode(updatedHead, options));
      return;
    }

    long newHeadPageId = allocateMetadataPage(header);
    FreeListPage newHead = new FreeListPage(newHeadPageId, head.pageId(), java.util.List.of(pageId));
    pageStore.writePage(newHeadPageId, freeListCodec.encode(newHead, options));
    pageStore.writeHeader(
        new Header(header.rootPageId(), newHeadPageId, newHeadPageId + 1, header.pageSize()));
  }

  private Long popFreePage(Header header) {
    Header currentHeader = header;
    while (currentHeader.freeListHead() != options.nullPageId()) {
      // The header points at the current free-list head. A head can be empty after previous
      // allocations drained it, so allocation may need to walk to the next free-list page.
      FreeListPage head =
          freeListCodec.decode(
              pageStore.readPage(currentHeader.freeListHead()),
              options,
              currentHeader.freeListHead());
      if (!head.freePageIds().isEmpty()) {
        // Reuse data pages in LIFO order from the active head before growing the file.
        ArrayList<Long> freePageIds = new ArrayList<>(head.freePageIds());
        long pageId = freePageIds.removeLast();
        FreeListPage updatedHead =
            new FreeListPage(head.pageId(), head.nextPageId(), freePageIds);
        pageStore.writePage(head.pageId(), freeListCodec.encode(updatedHead, options));
        return pageId;
      }

      if (head.nextPageId() == options.nullPageId()) {
        // Keep a single empty terminal head around. Future releasePage() calls can refill it
        // without allocating another free-list metadata page.
        return null;
      }

      // This head is empty but older free pages may exist in the chain. Move the header to the
      // next free-list page and keep trying before falling back to file extension.
      pageStore.writeHeader(
          new Header(
              currentHeader.rootPageId(),
              head.nextPageId(),
              currentHeader.filePageCount(),
              currentHeader.pageSize()));
      currentHeader = pageStore.readHeader();
    }

    return null;
  }

  private long allocateMetadataPage(Header header) {
    long pageId = header.filePageCount();
    pageStore.ensurePageCount(pageId + 1);
    return pageId;
  }
}
