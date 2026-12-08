package com.faf.jiggly.pocket.adapter.out.storage;

import com.faf.jiggly.pocket.domain.port.FileStorage;
import com.faf.jiggly.pocket.domain.usecase.EncryptionService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.UUID;

@Component
public class EncryptedFileStore implements FileStorage {
    private final Path root;
    private final EncryptionService encryption;

    public EncryptedFileStore(@Value("${jiggly.storage-dir:uploads}") String dir,
                              EncryptionService encryption) throws IOException {
        this.root = Path.of(dir).toAbsolutePath().normalize();
        this.encryption = encryption;
        Files.createDirectories(root);
    }

    /** Encrypts the bytes, writes them under a random name, returns that name. */
    @Override
    public String store(byte[] plainBytes) {
        var storedName = UUID.randomUUID().toString();
        try {
            Files.write(pathOf(storedName), encryption.encrypt(plainBytes));
        } catch (IOException e) {
            throw new UncheckedIOException("Could not write file", e);
        }
        return storedName;
    }

    /**
     * Throws {@link UncheckedIOException} with a {@link NoSuchFileException} cause if the file is not there
     * (e.g. a record created by a local run, whose file is in the local uploads folder, not in the Docker volume).
     */
    @Override
    public byte[] read(String storedName) {
        try {
            return encryption.decrypt(Files.readAllBytes(pathOf(storedName)));
        } catch (NoSuchFileException e) {
            throw new UncheckedIOException("Stored file not found", e);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read file", e);
        }
    }

    @Override
    public boolean delete(String storedName) {
        try {
            return Files.deleteIfExists(pathOf(storedName));
        } catch (IOException e) {
            throw new UncheckedIOException("Could not delete file", e);
        }
    }

    /** Only UUID names are accepted, so no path tricks (../, absolute paths) can escape the root. */
    private Path pathOf(String storedName) {
        var name = UUID.fromString(storedName).toString();   // throws if it is not a UUID
        return root.resolve(name);
    }
}
