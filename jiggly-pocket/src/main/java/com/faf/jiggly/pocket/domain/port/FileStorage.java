package com.faf.jiggly.pocket.domain.port;

/** Stores file contents; implementations decide where and how (encrypted on disk, MinIO, ...). */
public interface FileStorage {

    /** Stores the bytes and returns the generated name to read them back with. */
    String store(byte[] plainBytes);

    byte[] read(String storedName);

    /**
     * Removes the stored file. Returns {@code false} (and does nothing) if it was already gone.
     * Throws {@link java.io.UncheckedIOException} if it exists but cannot be removed.
     */
    boolean delete(String storedName);
}
