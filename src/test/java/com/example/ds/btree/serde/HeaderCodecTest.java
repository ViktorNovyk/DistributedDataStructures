package com.example.ds.btree.serde;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.ds.btree.BTreeException;
import com.example.ds.btree.BTreeOptions;
import com.example.ds.btree.page.Header;
import com.example.ds.btree.page.PageType;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

class HeaderCodecTest {
  private final HeaderCodec codec = new HeaderCodec();
  private final BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);

  @Test
  void roundTripsHeader() {
    Header header = new Header(1, 9, 12, options.pageSize());

    ByteBuffer encoded = codec.encode(header, options);
    Header decoded = codec.decode(encoded, options);

    assertThat(decoded).isEqualTo(header);
  }

  @Test
  void encodedHeaderIsExactlyOnePage() {
    Header header = new Header(1, 0, 2, options.pageSize());

    ByteBuffer encoded = codec.encode(header, options);

    assertThat(encoded.capacity()).isEqualTo(options.pageSize());
    assertThat(encoded.position()).isZero();
    assertThat(encoded.limit()).isEqualTo(options.pageSize());
  }

  @Test
  void writesHeaderMarkerAtStartOfPage() {
    Header header = new Header(1, 0, 2, options.pageSize());

    ByteBuffer encoded = codec.encode(header, options);

    assertThat(encoded.get(0)).isEqualTo(PageType.HEADER.marker());
  }

  @Test
  void zeroFillsUnusedBytes() {
    Header header = new Header(1, 0, 2, options.pageSize());

    ByteBuffer encoded = codec.encode(header, options);

    for (int i = 29; i < encoded.capacity(); i++) {
      assertThat(encoded.get(i)).isZero();
    }
  }

  @Test
  void rejectsWrongMarker() {
    Header header = new Header(1, 0, 2, options.pageSize());
    ByteBuffer encoded = codec.encode(header, options);
    encoded.put(0, PageType.LEAF.marker());

    assertThrows(BTreeException.class, () -> codec.decode(encoded, options));
  }

  @Test
  void rejectsWrongStoredPageSize() {
    Header header = new Header(1, 0, 2, options.pageSize());
    ByteBuffer encoded = codec.encode(header, options);
    encoded.putInt(25, 512);

    assertThrows(BTreeException.class, () -> codec.decode(encoded, options));
  }

  @Test
  void rejectsWrongBufferSize() {
    ByteBuffer tooSmall = ByteBuffer.allocate(128).order(ByteOrder.BIG_ENDIAN);
    tooSmall.put(PageType.HEADER.marker());
    tooSmall.position(0);

    assertThrows(BTreeException.class, () -> codec.decode(tooSmall, options));
  }

  @Test
  void rejectsHeaderWithDifferentConfiguredPageSize() {
    Header header = new Header(1, 0, 2, 512);

    assertThrows(BTreeException.class, () -> codec.encode(header, options));
  }
}
