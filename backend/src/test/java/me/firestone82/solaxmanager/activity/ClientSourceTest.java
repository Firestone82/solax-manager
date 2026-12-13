package me.firestone82.solaxmanager.activity;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ClientSourceTest {

    @Test
    void theBrowserIsToldFromItsUserAgent() {
        assertThat(ClientSource.describe("Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"))
                .isEqualTo("Android · Chrome");
        assertThat(ClientSource.describe("Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1"))
                .isEqualTo("iPhone · Safari");
        assertThat(ClientSource.describe("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36 Edg/131.0"))
                .isEqualTo("Windows · Edge");
        assertThat(ClientSource.describe("Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:133.0) Gecko/20100101 Firefox/133.0"))
                .isEqualTo("Windows · Firefox");
        assertThat(ClientSource.describe("curl/8.4.0")).isEqualTo("curl");
        assertThat(ClientSource.describe(null)).isNull();
    }

    @Test
    void aNameIsTrimmedAndCapped() {
        assertThat(ClientSource.cleanName("  Pavel \t telefon \n")).isEqualTo("Pavel telefon");
        assertThat(ClientSource.cleanName("   ")).isNull();
        assertThat(ClientSource.cleanName("x".repeat(100))).hasSize(ClientSource.MAX_NAME);
    }
}
