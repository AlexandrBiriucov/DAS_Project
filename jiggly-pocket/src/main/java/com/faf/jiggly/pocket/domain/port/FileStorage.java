package com.faf.jiggly.pocket.domain.port;

/** Stores file contents; implementations decide where and how (encrypted on disk, MinIO, ...). */
public interface FileStorage {

    /** Stores the bytes and returns the generated name to read them back with. */
    String store(byte[] plainBytes);

    byte[] read(String storedName);

    /** Removes the stored file; does nothing if it is already gone. */
    void delete(String storedName);
}
