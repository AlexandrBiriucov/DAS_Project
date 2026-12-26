package com.faf.jiggly.pocket.domain.usecase;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** RF.3: a file keeps its ending, whatever is sent. No Spring, no Docker. */
class FileNameTests {

    @ParameterizedTest
    @CsvSource({
            "photo.png,   holiday,          holiday.png",
            "photo.png,   holiday.png,      holiday.png",       // not added twice
            "photo.PNG,   holiday.png,      holiday.PNG",       // as it was
            "photo.png,   virus.pdf,        virus.pdf.png",     // still says what it is
            "photo.png,   virus.exe,        virus.exe.png",
            "photo.png,   holiday.png.png,  holiday.png.png",
            "a.b.txt,     summer 2026,      summer 2026.txt",
            "'x.txt',     '  notes  ',      notes.txt",
            "README,      notes,            notes",
            "from 1.2 to 1.5 pm, 2. try,    2. try"})           // a dot alone is no ending
    void theEndingAlwaysStays(String current, String wanted, String expected) {
        assertThat(FileName.renamed(current, wanted)).isEqualTo(expected);
    }

    @Test
    void aFileWithoutAnEndingDoesNotGetOne() {
        // "README" is a text: "README.png" would lie, the upload refuses that too
        assertThatThrownBy(() -> FileName.renamed("README", "photo.png")).isInstanceOf(FileName.InvalidNameException.class);
    }

    @Test
    void onlyTheEndingIsNoName() {
        assertThatThrownBy(() -> FileName.renamed("photo.png", " .png")).hasMessage("Name is required");
        assertThatThrownBy(() -> FileName.renamed("photo.png", "   ")).hasMessage("Name is required");
    }

    @Test
    void theLimitIncludesTheEnding() {
        assertThat(FileName.renamed("photo.png", "x".repeat(251))).hasSize(255);
        assertThatThrownBy(() -> FileName.renamed("photo.png", "x".repeat(252))).hasMessage("File name must be at most 255 characters");
    }
}
