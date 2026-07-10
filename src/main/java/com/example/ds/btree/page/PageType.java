package com.example.ds.btree.page;

import com.example.ds.btree.BTreeException;

public enum PageType {
  HEADER((byte) 0x2A),
  LEAF((byte) 0x01),
  INTERNAL((byte) 0x02),
  FREE_LIST((byte) 0x03);

  private final byte marker;

  PageType(byte marker) {
    this.marker = marker;
  }

  public byte marker() {
    return marker;
  }

  public static PageType fromMarker(byte marker) {
    for (PageType pageType : values()) {
      if (pageType.marker == marker) {
        return pageType;
      }
    }

    throw new BTreeException(
        "Unknown page type marker: 0x" + Integer.toHexString(Byte.toUnsignedInt(marker)));
  }
}
