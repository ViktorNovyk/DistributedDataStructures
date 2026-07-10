package com.example.ds.btree.serde;

import com.example.ds.btree.BTreeException;
import java.nio.ByteBuffer;

final class CodecBuffers {
  private CodecBuffers() {}

  static void putBytes(ByteBuffer page, byte[] bytes) {
    page.putInt(bytes.length);
    page.put(bytes);
  }

  static byte[] readBytes(ByteBuffer input, String fieldName) {
    int length = input.getInt();
    if (length < 0) {
      throw new BTreeException(fieldName + " length must be non-negative");
    }
    if (length > input.remaining()) {
      throw new BTreeException(
          fieldName + " length " + length + " exceeds remaining page bytes " + input.remaining());
    }

    byte[] bytes = new byte[length];
    input.get(bytes);
    return bytes;
  }
}
