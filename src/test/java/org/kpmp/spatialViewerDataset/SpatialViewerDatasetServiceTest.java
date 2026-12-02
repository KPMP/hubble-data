package org.kpmp.spatialViewerDataset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.env.Environment;
import org.springframework.http.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestTemplate;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class SpatialViewerDatasetServiceTest {

    private static final String HOST = "https://es-test:9200";
    private static final String INDEX = "test-index";
    private static final String API_KEY = "test-key";
    private static final String RELEASE_DATE = "Jan 2026";
    private static final String INDEX_URL = HOST + "/" + INDEX;
    private static final String DELETE_URL = INDEX_URL + "?ignore_unavailable=true";
    private static final String BULK_URL = HOST + "/_bulk";

    private final ObjectMapper mapper = new ObjectMapper();

    @Mock private SpatialViewerExternalLinkRepository externalLinkRepo;
    @Mock private SpatialViewerFileDatasetRepository fileRepo;
    @Mock private RestTemplate restTemplate;
    @Mock private Environment env;

    private SpatialViewerDatasetService service;

    @BeforeEach
    void setUp() {
        service = spy(new SpatialViewerDatasetService(externalLinkRepo, fileRepo, restTemplate, env));
        ReflectionTestUtils.setField(service, "elasticsearchHost", HOST);
        ReflectionTestUtils.setField(service, "indexName", INDEX);
        ReflectionTestUtils.setField(service, "esApiKey", API_KEY);
        ReflectionTestUtils.setField(service, "recentlyReleasedDate", RELEASE_DATE);
    }

    @Test
    void returnsEmptyListWhenBothRepositoriesAreEmpty() throws Exception {
        assertThat(service.getSpatialViewerDataset()).isEmpty();
    }

    @Test
    void combinesFilesAndExternalLinks() throws Exception {
        SpatialViewerFileDataset file = file("file-1", "1.00");
        SpatialViewerExternalLinkDataset link = link("http://link-1", "1.00");
        when(fileRepo.findAll()).thenReturn(List.of(file));
        when(externalLinkRepo.findAll()).thenReturn(List.of(link));

        List<SpatialViewerDataset> result = service.getSpatialViewerDataset();

        assertThat(result).containsExactlyInAnyOrder(file, link);
    }

    @Test
    void flagsFilesAtTheMaxReleaseAsRecentlyReleased() throws Exception {
        SpatialViewerFileDataset latest = file("latest", "2.00");
        SpatialViewerFileDataset older = file("older", "1.00");
        when(fileRepo.max()).thenReturn(new BigDecimal("2.00"));
        when(fileRepo.findAll()).thenReturn(List.of(latest, older));

        service.getSpatialViewerDataset();

        verify(latest).setReleaseVersionDisplay("Recently Released - " + RELEASE_DATE);
        verify(older, never()).setReleaseVersionDisplay(anyString());
    }

    @Test
    void clearsReleaseDisplayWhenReleaseVersionIsNull() throws Exception {
        SpatialViewerFileDataset noRelease = file("no-release", null);
        SpatialViewerExternalLinkDataset linkNoRelease = link("http://no-release", null);
        when(fileRepo.findAll()).thenReturn(List.of(noRelease));
        when(externalLinkRepo.findAll()).thenReturn(List.of(linkNoRelease));

        service.getSpatialViewerDataset();

        verify(noRelease).setReleaseVersionDisplay(null);
        verify(linkNoRelease).setReleaseVersionDisplay(null);
    }

    @Test
    void usesTheHigherMaxAcrossFilesAndLinks() throws Exception {
        SpatialViewerFileDataset file = file("file-1", "1.00");
        SpatialViewerExternalLinkDataset link = link("http://link-1", "2.00");
        when(fileRepo.max()).thenReturn(new BigDecimal("1.00"));
        when(externalLinkRepo.max()).thenReturn(new BigDecimal("2.00"));
        when(fileRepo.findAll()).thenReturn(List.of(file));
        when(externalLinkRepo.findAll()).thenReturn(List.of(link));

        service.getSpatialViewerDataset();

        verify(link).setReleaseVersionDisplay("Recently Released - " + RELEASE_DATE);
        verify(file, never()).setReleaseVersionDisplay(anyString());
    }

    @Test
    void flagsBothWhenFileAndLinkMaxesAreEqual() throws Exception {
        SpatialViewerFileDataset file = file("file-1", "3.00");
        SpatialViewerExternalLinkDataset link = link("http://link-1", "3.00");
        when(fileRepo.max()).thenReturn(new BigDecimal("3.00"));
        when(externalLinkRepo.max()).thenReturn(new BigDecimal("3.00"));
        when(fileRepo.findAll()).thenReturn(List.of(file));
        when(externalLinkRepo.findAll()).thenReturn(List.of(link));

        service.getSpatialViewerDataset();

        verify(file).setReleaseVersionDisplay("Recently Released - " + RELEASE_DATE);
        verify(link).setReleaseVersionDisplay("Recently Released - " + RELEASE_DATE);
    }

    @Test
    void treatsMissingMaxAsZeroWhenOnlyOneRepositoryHasData() throws Exception {
        SpatialViewerFileDataset file = file("file-1", "1.00");
        when(fileRepo.max()).thenReturn(new BigDecimal("1.00"));
        when(fileRepo.findAll()).thenReturn(List.of(file));

        service.getSpatialViewerDataset();

        verify(file).setReleaseVersionDisplay("Recently Released - " + RELEASE_DATE);
    }

    @Test
    void deduplicatesFilesByDlFileId() throws Exception {
        SpatialViewerFileDataset first = file("same-id", "1.00");
        SpatialViewerFileDataset second = file("same-id", "1.00");
        when(fileRepo.findAll()).thenReturn(List.of(first, second));

        List<SpatialViewerDataset> result = service.getSpatialViewerDataset();

        assertThat(result).containsExactly(second);   // last one wins
    }

    @Test
    void deduplicatesExternalLinksByUrl() throws Exception {
        SpatialViewerExternalLinkDataset first = link("http://same", "1.00");
        SpatialViewerExternalLinkDataset second = link("http://same", "1.00");
        when(externalLinkRepo.findAll()).thenReturn(List.of(first, second));

        List<SpatialViewerDataset> result = service.getSpatialViewerDataset();

        assertThat(result).containsExactly(second);
    }

    @Test
    void deletesThenCreatesIndexBeforeBulkLoading() throws Exception {
        givenDatasets(1);
        givenBulkSucceeds();

        service.loadElasticsearch();

        InOrder order = inOrder(restTemplate);
        order.verify(restTemplate).exchange(eq(DELETE_URL), eq(HttpMethod.DELETE), any(HttpEntity.class), eq(String.class));
        order.verify(restTemplate).exchange(eq(INDEX_URL), eq(HttpMethod.PUT), any(HttpEntity.class), eq(String.class));
        order.verify(restTemplate).postForObject(eq(BULK_URL), any(HttpEntity.class), eq(JsonNode.class));
    }

    @Test
    void deleteRequestIsAuthenticated() throws Exception {
        givenDatasets(1);
        givenBulkSucceeds();

        service.loadElasticsearch();

        ArgumentCaptor<HttpEntity> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).exchange(eq(DELETE_URL), eq(HttpMethod.DELETE), captor.capture(), eq(String.class));
        assertThat(captor.getValue().getHeaders().getFirst(HttpHeaders.AUTHORIZATION))
                .isEqualTo("ApiKey " + API_KEY);
    }

    @Test
    void createRequestSendsKeywordMappingAsJson() throws Exception {
        givenDatasets(1);
        givenBulkSucceeds();

        service.loadElasticsearch();

        ArgumentCaptor<HttpEntity> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).exchange(eq(INDEX_URL), eq(HttpMethod.PUT), captor.capture(), eq(String.class));
        HttpEntity<?> entity = captor.getValue();

        assertThat(entity.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(entity.getHeaders().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("ApiKey " + API_KEY);

        JsonNode mapping = mapper.readTree((String) entity.getBody());
        assertThat(mapping.path("mappings").path("dynamic_templates").get(0)
                .path("strings_as_keyword").path("mapping").path("type").asString())
                .isEqualTo("keyword");
    }

    @Test
    void doesNotTouchTheIndexIfLoadingDatasetsFails() throws Exception {
        doThrow(new RuntimeException("db down")).when(service).getSpatialViewerDataset();

        assertThatThrownBy(() -> service.loadElasticsearch()).hasMessage("db down");

        verifyNoInteractions(restTemplate);
    }

    @Test
    void doesNotBulkLoadIfDeleteFails() throws Exception {
        givenDatasets(1);
        when(restTemplate.exchange(eq(DELETE_URL), eq(HttpMethod.DELETE), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> service.loadElasticsearch()).isInstanceOf(HttpServerErrorException.class);

        verify(restTemplate, never()).exchange(eq(INDEX_URL), eq(HttpMethod.PUT), any(HttpEntity.class), eq(String.class));
        verify(restTemplate, never()).postForObject(eq(BULK_URL), any(HttpEntity.class), eq(JsonNode.class));
    }

    @Test
    void doesNotBulkLoadIfCreateFails() throws Exception {
        givenDatasets(1);
        when(restTemplate.exchange(eq(DELETE_URL), eq(HttpMethod.DELETE), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok(""));
        when(restTemplate.exchange(eq(INDEX_URL), eq(HttpMethod.PUT), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> service.loadElasticsearch()).isInstanceOf(HttpServerErrorException.class);

        verify(restTemplate, never()).postForObject(eq(BULK_URL), any(HttpEntity.class), eq(JsonNode.class));
    }

    @Test
    void bulkBodyIsNdjsonWithAnActionLinePerDocument() throws Exception {
        givenDatasets(3);
        givenBulkSucceeds();

        service.loadElasticsearch();

        ArgumentCaptor<HttpEntity> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForObject(eq(BULK_URL), captor.capture(), eq(JsonNode.class));
        HttpEntity<?> entity = captor.getValue();

        assertThat(entity.getHeaders().getContentType())
                .isEqualTo(MediaType.parseMediaType("application/x-ndjson"));
        assertThat(entity.getHeaders().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("ApiKey " + API_KEY);

        String body = (String) entity.getBody();
        assertThat(body).endsWith("\n");

        String[] lines = body.split("\n");
        assertThat(lines).hasSize(6);

        Set<String> ids = new HashSet<>();
        for (int i = 0; i < lines.length; i += 2) {
            JsonNode action = mapper.readTree(lines[i]);
            assertThat(action.path("index").path("_index").asString()).isEqualTo(INDEX);
            String id = action.path("index").path("_id").asString();
            assertThat(id).isNotBlank();
            ids.add(id);
            assertThat(mapper.readTree(lines[i + 1]).isObject()).isTrue();
        }
        assertThat(ids).hasSize(3);
    }

    @Test
    void splitsLargeLoadsIntoBatchesOf500() throws Exception {
        givenDatasets(1200);
        givenBulkSucceeds();

        SpatialViewerDatasetService.LoadResult result = service.loadElasticsearch();

        ArgumentCaptor<HttpEntity> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate, times(3)).postForObject(eq(BULK_URL), captor.capture(), eq(JsonNode.class));

        List<Integer> docsPerBatch = new ArrayList<>();
        for (HttpEntity<?> entity : captor.getAllValues()) {
            docsPerBatch.add(((String) entity.getBody()).split("\n").length / 2);
        }
        assertThat(docsPerBatch).containsExactly(500, 500, 200);
        assertThat(result.indexed()).isEqualTo(1200);
    }

    @Test
    void countsEveryIndexedDocument() throws Exception {
        givenDatasets(5);
        givenBulkSucceeds();

        SpatialViewerDatasetService.LoadResult result = service.loadElasticsearch();

        assertThat(result.indexed()).isEqualTo(5);
        assertThat(result.failed()).isZero();
        assertThat(result.errors()).isEmpty();
    }

    @Test
    void reportsPartialFailuresWithTheirReason() throws Exception {
        givenDatasets(2);
        JsonNode response = mapper.readTree("""
            {
              "errors": true,
              "items": [
                { "index": { "_id": "good-id", "status": 201 } },
                { "index": { "_id": "bad-id", "status": 400,
                             "error": { "type": "mapper_parsing_exception",
                                        "reason": "failed to parse field" } } }
              ]
            }""");
        when(restTemplate.postForObject(eq(BULK_URL), any(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(response);

        SpatialViewerDatasetService.LoadResult result = service.loadElasticsearch();

        assertThat(result.indexed()).isEqualTo(1);
        assertThat(result.failed()).isEqualTo(1);
        assertThat(result.errors()).containsExactly("bad-id: failed to parse field");
    }

    @Test
    void emptyDatasetRecreatesIndexButSendsNoBulkRequest() throws Exception {
        givenDatasets(0);

        SpatialViewerDatasetService.LoadResult result = service.loadElasticsearch();

        verify(restTemplate).exchange(eq(DELETE_URL), eq(HttpMethod.DELETE), any(HttpEntity.class), eq(String.class));
        verify(restTemplate).exchange(eq(INDEX_URL), eq(HttpMethod.PUT), any(HttpEntity.class), eq(String.class));
        verify(restTemplate, never()).postForObject(eq(BULK_URL), any(HttpEntity.class), eq(JsonNode.class));
        assertThat(result.indexed()).isZero();
        assertThat(result.failed()).isZero();
    }

    private SpatialViewerFileDataset file(String dlFileId, String releaseVersion) {
        SpatialViewerFileDataset file = mock(SpatialViewerFileDataset.class);
        when(file.getDlFileId()).thenReturn(dlFileId);
        when(file.getReleaseVersion()).thenReturn(releaseVersion == null ? null : new BigDecimal(releaseVersion));
        return file;
    }

    private SpatialViewerExternalLinkDataset link(String externalLink, String releaseVersion) {
        SpatialViewerExternalLinkDataset link = mock(SpatialViewerExternalLinkDataset.class);
        when(link.getExternalLink()).thenReturn(externalLink);
        when(link.getReleaseVersion()).thenReturn(releaseVersion == null ? null : new BigDecimal(releaseVersion));
        return link;
    }

    private void givenDatasets(int count) throws Exception {
        List<SpatialViewerDataset> datasets = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            SpatialViewerFileDataset dataset = new SpatialViewerFileDataset();
            dataset.setRedcapId(String.valueOf(i + 1));
            datasets.add(dataset);
        }
        doReturn(datasets).when(service).getSpatialViewerDataset();
    }

    private void givenBulkSucceeds() {
        lenient().when(restTemplate.postForObject(eq(BULK_URL), any(HttpEntity.class), eq(JsonNode.class)))
                .thenAnswer(invocation -> {
                    HttpEntity<?> entity = invocation.getArgument(1);
                    int docs = ((String) entity.getBody()).split("\n").length / 2;
                    StringBuilder items = new StringBuilder();
                    for (int i = 0; i < docs; i++) {
                        if (i > 0) items.append(',');
                        items.append("{\"index\":{\"_id\":\"id-").append(i).append("\",\"status\":201}}");
                    }
                    return mapper.readTree("{\"errors\":false,\"items\":[" + items + "]}");
                });
    }
}