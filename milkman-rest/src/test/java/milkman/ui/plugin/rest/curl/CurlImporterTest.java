package milkman.ui.plugin.rest.curl;

import milkman.ui.plugin.rest.domain.RestBodyAspect;
import milkman.ui.plugin.rest.domain.RestHeaderAspect;
import milkman.ui.plugin.rest.domain.RestRequestContainer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import static org.assertj.core.api.Assertions.assertThat;

class CurlImporterTest {


    @Test
    void shouldParseCommand(){
        var args = CurlImporter.translateCommandline("curl -H \"X-you-and-me: yes\" -H 'unix: header' ^\n \\\n www.love.com");
        assertThat(args).containsExactly("curl",
                "-H", "X-you-and-me: yes",
                "-H", "unix: header",
                "www.love.com");
    }

    @Test
    void shouldParseCommandPostCompressed(){
        var args = CurlImporter.translateCommandline("curl --data-binary \"{\\\"somekey\\\":\\\"somevalue\\\"}\" --compressed \"https://api.leboncoin.fr/api/adfinder/v1/around_me\"");
        assertThat(args).containsExactly("curl",
            "--data-binary",
            "{\"somekey\":\"somevalue\"}",
            "--compressed",
            "https://api.leboncoin.fr/api/adfinder/v1/around_me");
    }

    @Test
    void shouldImportDataUrlencodeWithLocationFlag() {
        var request = CurlImporter.parse("curl --location 'http://test.com/salary/ria/gateway/get_ents_zik' \\\r\n"
            + "--data-urlencode 'ents=[{\"inn\":\"5430100400\",\"kpp\":\"543001001\"}]'");

        assertThat(request.getUrl()).isEqualTo("http://test.com/salary/ria/gateway/get_ents_zik");
        assertThat(request.getHttpMethod()).isEqualTo("POST");
        assertThat(body(request)).isEqualTo("ents=%5B%7B%22inn%22%3A%225430100400%22%2C%22kpp%22%3A%22543001001%22%7D%5D");
        assertThat(headers(request)).containsExactly("Content-Type: application/x-www-form-urlencoded");
    }

    @Test
    void shouldUrlEncodeDataLikeCurl() {
        assertThat(CurlImporter.urlEncodeData("a b&c")).isEqualTo("a%20b%26c");
        assertThat(CurlImporter.urlEncodeData("=a b")).isEqualTo("a%20b");
        assertThat(CurlImporter.urlEncodeData("name=a=b")).isEqualTo("name=a%3Db");
        assertThat(CurlImporter.urlEncodeData("name@file.txt")).isEqualTo("name@file.txt");
        assertThat(CurlImporter.urlEncodeData("@file.txt")).isEqualTo("@file.txt");
    }

    @Test
    void shouldJoinMultipleDataOptions() {
        var request = CurlImporter.parse("curl -d a=1 --data-urlencode 'b=x y' --data-raw c=3 https://example.com");

        assertThat(request.getUrl()).isEqualTo("https://example.com");
        assertThat(body(request)).isEqualTo("a=1&b=x%20y&c=3");
    }

    @Test
    void shouldSkipFlagsWithoutValueWhenLookingForUrl() {
        var request = CurlImporter.parse("curl -sSL -k -H 'Accept: text/plain' -X PUT --compressed https://example.com -H 'Content-Type: application/json' -d '{}'");

        assertThat(request.getUrl()).isEqualTo("https://example.com");
        assertThat(request.getHttpMethod()).isEqualTo("PUT");
        assertThat(body(request)).isEqualTo("{}");
        assertThat(headers(request)).containsExactly("Accept: text/plain", "Content-Type: application/json");
    }

    @Test
    void shouldImportGetWithoutBody() {
        var request = CurlImporter.parse("curl -L https://example.com");

        assertThat(request.getUrl()).isEqualTo("https://example.com");
        assertThat(request.getHttpMethod()).isEqualTo("GET");
        assertThat(body(request)).isEmpty();
        assertThat(headers(request)).isEmpty();
    }

    @Test
    void shouldMoveDataIntoQueryStringWithGet() {
        var request = CurlImporter.parse("curl -G https://example.com/search?lang=en -d q=milk --data-urlencode 'tag=a b'");

        assertThat(request.getUrl()).isEqualTo("https://example.com/search?lang=en&q=milk&tag=a%20b");
        assertThat(request.getHttpMethod()).isEqualTo("GET");
        assertThat(body(request)).isEmpty();
        assertThat(headers(request)).isEmpty();
    }

    @Test
    void shouldStartQueryStringWithGetWhenUrlHasNone() {
        var request = CurlImporter.parse("curl --get -d q=milk https://example.com/search");

        assertThat(request.getUrl()).isEqualTo("https://example.com/search?q=milk");
        assertThat(request.getHttpMethod()).isEqualTo("GET");
    }

    @Test
    void shouldTurnUserIntoBasicAuthHeader() {
        var request = CurlImporter.parse("curl -u user:pass https://example.com");

        assertThat(headers(request)).containsExactly("Authorization: Basic dXNlcjpwYXNz");
    }

    @Test
    void shouldUseEmptyPasswordForUserWithoutPassword() {
        var request = CurlImporter.parse("curl --user user https://example.com");

        assertThat(headers(request)).containsExactly("Authorization: Basic dXNlcjo=");
    }

    @Test
    void shouldKeepExplicitAuthorizationHeaderOverUser() {
        var request = CurlImporter.parse("curl -u user:pass -H 'Authorization: Bearer token' https://example.com");

        assertThat(headers(request)).containsExactly("Authorization: Bearer token");
    }

    @Test
    void shouldIgnoreUserForNonBasicAuthSchemes() {
        var request = CurlImporter.parse("curl --digest -u user:pass https://example.com");

        assertThat(headers(request)).isEmpty();
    }

    @Test
    void shouldReadInlineOptionValues() {
        var request = CurlImporter.parse("curl -XPUT -HAccept:text/plain --header=X-Id:1 -d{} https://example.com");

        assertThat(request.getUrl()).isEqualTo("https://example.com");
        assertThat(request.getHttpMethod()).isEqualTo("PUT");
        assertThat(body(request)).isEqualTo("{}");
        assertThat(headers(request)).containsExactly("Accept: text/plain", "X-Id: 1", "Content-Type: application/x-www-form-urlencoded");
    }

    @Test
    void shouldReadLongOptionWithEquals() {
        var request = CurlImporter.parse("curl --request=DELETE --url=https://example.com/1");

        assertThat(request.getUrl()).isEqualTo("https://example.com/1");
        assertThat(request.getHttpMethod()).isEqualTo("DELETE");
    }

    @Test
    void shouldReadValueOfCombinedShortFlags() {
        assertThat(CurlImporter.parse("curl -sX POST https://example.com").getHttpMethod()).isEqualTo("POST");
        assertThat(CurlImporter.parse("curl -sLXPATCH https://example.com").getHttpMethod()).isEqualTo("PATCH");
    }

    @Test
    void shouldRejectNonCurlCommand() {
        assertThatThrownBy(() -> CurlImporter.parse("wget https://example.com"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CurlImporter.parse("curl -L"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    private static String body(RestRequestContainer request) {
        return request.getAspect(RestBodyAspect.class).orElseThrow().getBody();
    }

    private static java.util.List<String> headers(RestRequestContainer request) {
        return request.getAspect(RestHeaderAspect.class).orElseThrow().getEntries().stream()
            .map(h -> h.getName() + ": " + h.getValue())
            .toList();
    }
}
