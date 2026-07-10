package com.example.ds.btree.serde;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.ds.btree.BTreeException;
import com.example.ds.btree.BTreeOptions;
import com.example.ds.btree.page.FreeListPage;
import com.example.ds.btree.page.PageType;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class FreeListCodecTest {
  private final FreeListCodec codec = new FreeListCodec();
  private final BTreeOptions options = new BTreeOptions(128, ByteOrder.BIG_ENDIAN, 0);

  @Test
  void roundTripsEmptyFreeListPage() {
    FreeListPage page = new FreeListPage(5, 0, List.of());

    FreeListPage decoded = codec.decode(codec.encode(page, options), options, 5);

    assertThat(decoded).isEqualTo(page);
  }

  @Test
  void roundTripsFullFreeListPage() {
    List<Long> ids = new ArrayList<>();
    for (int i = 0; i < codec.maxFreePageIds(options.pageSize()); i++) {
      ids.add((long) i + 10);
    }
    FreeListPage page = new FreeListPage(5, 9, ids);

    FreeListPage decoded = codec.decode(codec.encode(page, options), options, 5);

    assertThat(decoded).isEqualTo(page);
  }

  @Test
  void encodesPageMarkerAndFullPageBuffer() {
    FreeListPage page = new FreeListPage(5, 0, List.of(2L, 3L));

    ByteBuffer encoded = codec.encode(page, options);

    assertThat(encoded.get(0)).isEqualTo(PageType.FREE_LIST.marker());
    assertThat(encoded.capacity()).isEqualTo(options.pageSize());
    assertThat(encoded.limit()).isEqualTo(options.pageSize());
    assertThat(encoded.position()).isZero();
  }

  @Test
  void zeroFillsUnusedBytes() {
    FreeListPage page = new FreeListPage(5, 0, List.of(2L));

    ByteBuffer encoded = codec.encode(page, options);
    int serializedSize = 1 + 8 + 8 + 4 + 8;

    for (int i = serializedSize; i < encoded.capacity(); i++) {
      assertThat(encoded.get(i)).isZero();
    }
  }

  @Test
  void rejectsTooManyFreePageIds() {
    List<Long> ids = new ArrayList<>();
    for (int i = 0; i <= codec.maxFreePageIds(options.pageSize()); i++) {
      ids.add((long) i + 10);
    }
    FreeListPage page = new FreeListPage(5, 0, ids);

    assertThrows(BTreeException.class, () -> codec.encode(page, options));
  }

  @Test
  void rejectsWrongMarker() {
    ByteBuffer encoded = codec.encode(new FreeListPage(5, 0, List.of()), options);
    encoded.put(0, PageType.LEAF.marker());

    assertThrows(BTreeException.class, () -> codec.decode(encoded, options, 5));
  }

  @Test
  void rejectsPageIdMismatch() {
    ByteBuffer encoded = codec.encode(new FreeListPage(5, 0, List.of()), options);

    assertThrows(BTreeException.class, () -> codec.decode(encoded, options, 6));
  }

  @Test
  void rejectsInvalidCount() {
    ByteBuffer negativeCount = codec.encode(new FreeListPage(5, 0, List.of()), options);
    negativeCount.putInt(17, -1);

    assertThrows(BTreeException.class, () -> codec.decode(negativeCount, options, 5));

    ByteBuffer excessiveCount = codec.encode(new FreeListPage(5, 0, List.of()), options);
    excessiveCount.putInt(17, codec.maxFreePageIds(options.pageSize()) + 1);

    assertThrows(BTreeException.class, () -> codec.decode(excessiveCount, options, 5));
  }

  @Test
  void rejectsWrongBufferSize() {
    ByteBuffer wrongSize = ByteBuffer.allocate(64).order(ByteOrder.BIG_ENDIAN);

    assertThrows(BTreeException.class, () -> codec.decode(wrongSize, options));
  }
}
