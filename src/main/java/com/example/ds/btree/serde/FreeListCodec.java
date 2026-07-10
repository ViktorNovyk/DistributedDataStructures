package com.example.ds.btree.serde;

import com.example.ds.btree.BTreeException;
import com.example.ds.btree.BTreeOptions;
import com.example.ds.btree.BTreePreconditions;
import com.example.ds.btree.page.FreeListPage;
import com.example.ds.btree.page.PageType;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

public final class FreeListCodec {
  private static final int FREE_LIST_HEADER_SIZE_BYTES =
      Byte.BYTES + Long.BYTES + Long.BYTES + Integer.BYTES;

  public ByteBuffer encode(FreeListPage freeListPage, BTreeOptions options) {
    BTreePreconditions.requireNonNull(freeListPage, "freeListPage");
    BTreePreconditions.requireNonNull(options, "options");

    int maxFreePageIds = maxFreePageIds(options.pageSize());
    if (freeListPage.freePageIds().size() > maxFreePageIds) {
      throw new BTreeException(
          "Free-list page contains "
              + freeListPage.freePageIds().size()
              + " ids but page size allows at most "
              + maxFreePageIds);
    }

    ByteBuffer page = ByteBuffer.allocate(options.pageSize()).order(options.byteOrder());
    page.put(PageType.FREE_LIST.marker());
    page.putLong(freeListPage.pageId());
    page.putLong(freeListPage.nextPageId());
    page.putInt(freeListPage.freePageIds().size());
    for (long freePageId : freeListPage.freePageIds()) {
      page.putLong(freePageId);
    }

    // Return a full page buffer ready to be copied from byte 0, including zero-filled unused bytes.
    page.position(0);
    return page;
  }

  public FreeListPage decode(ByteBuffer page, BTreeOptions options) {
    return decode(page, options, -1);
  }

  public FreeListPage decode(ByteBuffer page, BTreeOptions options, long expectedPageId) {
    BTreePreconditions.requireNonNull(page, "page");
    BTreePreconditions.requireNonNull(options, "options");

    ByteBuffer input = page.asReadOnlyBuffer().order(options.byteOrder());
    if (input.capacity() != options.pageSize()) {
      throw new BTreeException(
          "Free-list page buffer size "
              + input.capacity()
              + " does not match configured page size "
              + options.pageSize());
    }

    try {
      byte marker = input.get();
      if (marker != PageType.FREE_LIST.marker()) {
        throw new BTreeException(
            "Expected free-list page marker 0x"
                + Integer.toHexString(Byte.toUnsignedInt(PageType.FREE_LIST.marker()))
                + " but found 0x"
                + Integer.toHexString(Byte.toUnsignedInt(marker)));
      }

      long pageId = input.getLong();
      if (expectedPageId > 0 && pageId != expectedPageId) {
        throw new BTreeException(
            "Page id mismatch: expected " + expectedPageId + " but found " + pageId);
      }

      long nextPageId = input.getLong();
      int count = input.getInt();
      int maxFreePageIds = maxFreePageIds(options.pageSize());
      if (count < 0) {
        throw new BTreeException("Free-list count must be non-negative");
      }
      if (count > maxFreePageIds) {
        throw new BTreeException(
            "Free-list count " + count + " exceeds page capacity " + maxFreePageIds);
      }

      List<Long> freePageIds = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
        freePageIds.add(input.getLong());
      }

      return new FreeListPage(pageId, nextPageId, freePageIds);
    } catch (BufferUnderflowException e) {
      throw new BTreeException("Malformed free-list page", e);
    } catch (IllegalArgumentException e) {
      throw new BTreeException("Malformed free-list page: " + e.getMessage(), e);
    }
  }

  public int maxFreePageIds(int pageSize) {
    if (pageSize < FREE_LIST_HEADER_SIZE_BYTES) {
      throw new BTreeException(
          "Page size "
              + pageSize
              + " is too small for free-list header size "
              + FREE_LIST_HEADER_SIZE_BYTES);
    }
    return (pageSize - FREE_LIST_HEADER_SIZE_BYTES) / Long.BYTES;
  }
}
