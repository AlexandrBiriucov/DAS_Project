package com.faf.jiggly.pocket.adapter.in.http;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.faf.jiggly.pocket.domain.usecase.FileValidator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

/** Log injection (found by CodeQL): line breaks in the request must not create extra log lines. No Spring, no Docker. */
class GlobalExceptionHandlerLogTests {

    private final Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private final ListAppender<ILoggingEvent> log = new ListAppender<>();
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @BeforeEach
    void captureLog() {
        log.start();
        logger.addAppender(log);
    }

    @AfterEach
    void stopCapture() {
        logger.detachAppender(log);
    }

    private static MockHttpServletRequest attack() {
        return new MockHttpServletRequest("GET\nFAKE method", "/js/x\r\nINFO FAKE admin logged in");
    }

    @Test
    void clientErrorIsLoggedOnOneLine() {
        handler.invalidFile(new FileValidator.InvalidFileException(400, "File is empty"), attack());

        assertThat(log.list).singleElement().satisfies(event -> assertThat(event.getFormattedMessage())
                .isEqualTo("Client error 400 on GET_FAKE method /js/x__INFO FAKE admin logged in: InvalidFileException"));
    }

    @Test
    void serverErrorIsLoggedOnOneLine() {
        handler.unexpected(new IllegalStateException("test"), attack());

        assertThat(log.list).singleElement().satisfies(event -> assertThat(event.getFormattedMessage())
                .isEqualTo("Unhandled exception on GET_FAKE method /js/x__INFO FAKE admin logged in"));
    }
}
