package com.faf.jiggly.pocket;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@SpringBootTest(properties = {
        "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jiggly.storage-dir=target/test-uploads"
})
@Import(TestcontainersConfiguration.class)
class JigglyPocketApplicationTests {

    @Test
    void contextLoads() {
    }
}
