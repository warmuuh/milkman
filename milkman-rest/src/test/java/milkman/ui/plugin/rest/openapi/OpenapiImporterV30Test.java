package milkman.ui.plugin.rest.openapi;

import lombok.SneakyThrows;
import milkman.domain.Collection;
import milkman.ui.plugin.rest.domain.RestRequestContainer;
import milkman.ui.plugin.rest.openapi.OpenapiImporterV30.NewEnvironemtKey;
import org.apache.commons.io.IOUtils;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

class OpenapiImporterV30Test {


    @Test
    @SneakyThrows
    void shouldReadSpec(){
        OpenapiImporterV30 importer = new OpenapiImporterV30();
        String yml = IOUtils.toString(getClass().getResourceAsStream("/openapi-example-v3.yml"));

        Collection collection = importer.importCollection(yml, Collections.emptyList()).getLeft();
        assertThat(collection.getName()).isEqualTo("Simple API overview");

        RestRequestContainer req1 = (RestRequestContainer) collection.getRequests().get(0);
        assertThat(req1.getName()).isEqualTo("listVersionsv2");
        assertThat(req1.getHttpMethod()).isEqualTo("GET");
        assertThat(req1.getUrl()).isEqualTo("{{simple-api-overview.server0}}/");
    }


    @Test
    @SneakyThrows
    void shouldReadSpecsServerObjects(){
        OpenapiImporterV30 importer = new OpenapiImporterV30();
        String yml = IOUtils.toString(getClass().getResourceAsStream("/openapi-example-v3.yml"));

        List<NewEnvironemtKey> newEnvKeys = importer.importCollection(yml, Collections.emptyList()).getRight();
        assertThat(newEnvKeys).hasSize(2);
        assertThat(newEnvKeys.get(0).getKeyName()).isEqualTo("simple-api-overview.server0");
        assertThat(newEnvKeys.get(0).getKeyValue()).isEqualTo("http://petstore.swagger.io/api");
        assertThat(newEnvKeys.get(1).getKeyName()).isEqualTo("simple-api-overview.test-server");
        assertThat(newEnvKeys.get(1).getKeyValue()).isEqualTo("http://petstore2.swagger.io/api");
    }

    @Test
    @SneakyThrows
    void shouldReadOpenApi31Spec(){
        OpenapiImporterV30 importer = new OpenapiImporterV30();
        String yml = IOUtils.toString(getClass().getResourceAsStream("/openapi-example-v31.yml"));

        var result = importer.importCollection(yml, Collections.emptyList());
        Collection collection = result.getLeft();
        assertThat(collection.getName()).isEqualTo("Simple API v31");
        assertThat(collection.getRequests()).hasSize(2);

        RestRequestContainer req1 = (RestRequestContainer) collection.getRequests().get(0);
        assertThat(req1.getName()).isEqualTo("listItems");
        assertThat(req1.getHttpMethod()).isEqualTo("GET");
        assertThat(req1.getUrl()).isEqualTo("{{simple-api-v31.production}}/items?q=");

        assertThat(result.getRight())
                .extracting(NewEnvironemtKey::getKeyName, NewEnvironemtKey::getKeyValue)
                .containsExactly(tuple("simple-api-v31.production", "https://api.example.com/v1"));
    }

    @Test
    void shouldFailWithParserMessagesOnInvalidSpec(){
        OpenapiImporterV30 importer = new OpenapiImporterV30();

        assertThatThrownBy(() -> importer.importCollection("not: an openapi spec", Collections.emptyList()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("Failed to parse OpenAPI spec");
    }

}
