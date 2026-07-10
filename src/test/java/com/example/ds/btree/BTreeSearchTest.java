package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class BTreeSearchTest {
  @Test
  void findsChildIndexUsingSeparatorUpperBound() {
    List<byte[]> separators = List.of(bytes("cat"), bytes("fox"));

    assertThat(BTreeSearch.findChildIndex(separators, bytes("ant"))).isZero();
    assertThat(BTreeSearch.findChildIndex(separators, bytes("cat"))).isEqualTo(1);
    assertThat(BTreeSearch.findChildIndex(separators, bytes("dog"))).isEqualTo(1);
    assertThat(BTreeSearch.findChildIndex(separators, bytes("fox"))).isEqualTo(2);
    assertThat(BTreeSearch.findChildIndex(separators, bytes("yak"))).isEqualTo(2);
  }

  @Test
  void findsExactKeyIndex() {
    List<byte[]> keys = List.of(bytes("ant"), bytes("bee"), bytes("cat"));

    assertThat(BTreeSearch.findKeyIndex(keys, bytes("ant"))).isZero();
    assertThat(BTreeSearch.findKeyIndex(keys, bytes("bee"))).isEqualTo(1);
    assertThat(BTreeSearch.findKeyIndex(keys, bytes("cat"))).isEqualTo(2);
    assertThat(BTreeSearch.findKeyIndex(keys, bytes("cow"))).isEqualTo(-1);
  }

  @Test
  void returnsMinusOneWhenExactKeyIsOutsideRange() {
    List<byte[]> keys = List.of(bytes("ant"), bytes("bee"), bytes("cat"));

    assertThat(BTreeSearch.findKeyIndex(keys, bytes("aaa"))).isEqualTo(-1);
    assertThat(BTreeSearch.findKeyIndex(keys, bytes("dog"))).isEqualTo(-1);
  }

  @Test
  void findsInsertionIndexUsingLowerBound() {
    List<byte[]> keys = List.of(bytes("ant"), bytes("bee"), bytes("cat"));

    assertThat(BTreeSearch.insertionIndex(keys, bytes("aaa"))).isZero();
    assertThat(BTreeSearch.insertionIndex(keys, bytes("ant"))).isZero();
    assertThat(BTreeSearch.insertionIndex(keys, bytes("bat"))).isEqualTo(1);
    assertThat(BTreeSearch.insertionIndex(keys, bytes("bee"))).isEqualTo(1);
    assertThat(BTreeSearch.insertionIndex(keys, bytes("cow"))).isEqualTo(3);
  }

  private static byte[] bytes(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }
}
