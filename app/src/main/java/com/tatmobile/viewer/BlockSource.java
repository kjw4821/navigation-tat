package com.tatmobile.viewer;

import java.io.Closeable;
import java.io.IOException;

/** Random access to a read-only source. Offset and length are bytes. */
public interface BlockSource extends Closeable {
    long size();
    byte[] read(long offset, int length) throws IOException;
}
