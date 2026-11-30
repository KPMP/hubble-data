package org.kpmp.spatialViewerDataset;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.io.IOException;
import java.math.BigDecimal;


@Service
public class SpatialViewerDatasetService  {
    private static final int EQUALITY_OPERATOR = 0;
	@Value("${enterprise-search.host}")
	private String enterpriseSearchHost;
	@Value("${enterprise-search.engine.name}")
	private String enterpriseSearchEngineName;
	private SpatialViewerExternalLinkRepository externalLinkRepo;
	private SpatialViewerFileDatasetRepository fileRepo;
    @Value("${recently-released-date}")
    private String recentlyReleasedDate;
	private RestTemplate restTemplate;
	private Environment env;
    @Value("${elasticsearch.host}")
    private String elasticsearchHost;
    @Value("${elasticsearch.index.name}")
    private String indexName;
    @Value("${elasticsearch.api-key}")
    private String esApiKey;

	public static class ESResponse {
		String id;
		List errors;

		public String getId() {
			return id;
		}

		public void setId(String id) {
			this.id = id;
		}

		public List getErrors() {
			return errors;
		}

		public void setErrors(List errors) {
			this.errors = errors;
		}
	}

    public record LoadResult(int indexed, int failed, List<String> errors) {}

	@Autowired
	public SpatialViewerDatasetService(
            SpatialViewerExternalLinkRepository externalLinkRepo,
            SpatialViewerFileDatasetRepository fileRepo, @Qualifier("esRestTemplate") RestTemplate restTemplate, Environment env) {
		this.externalLinkRepo = externalLinkRepo;
		this.fileRepo = fileRepo;
		this.restTemplate = restTemplate;
		this.env = env;
	}

  public List<SpatialViewerDataset> getSpatialViewerDataset() throws Exception {
    List <SpatialViewerDataset> datasetsFinal = new ArrayList<>();
    List <SpatialViewerFileDataset> datasets = new ArrayList<>();
    List <SpatialViewerExternalLinkDataset> externalLinkList = new ArrayList<>();
    Map<String, SpatialViewerFileDataset> fileMap = new HashMap<>();
    Map<String, SpatialViewerExternalLinkDataset> linkMap = new HashMap<>();
	BigDecimal maxFileReleaseVersion = fileRepo.max();
	BigDecimal maxLinkReleaseVersion = externalLinkRepo.max();
	if (maxFileReleaseVersion == null) {
		maxFileReleaseVersion = BigDecimal.ZERO;
	}
	if (maxLinkReleaseVersion == null) {
		maxLinkReleaseVersion = BigDecimal.ZERO;
	}
    BigDecimal maxReleaseVersion = new BigDecimal("0.00");
    if(maxFileReleaseVersion.compareTo(maxLinkReleaseVersion) > 0){
        maxReleaseVersion = maxFileReleaseVersion;
    }else if(maxFileReleaseVersion.compareTo(maxLinkReleaseVersion) == 0){
        maxReleaseVersion = maxFileReleaseVersion;
    }else{
        maxReleaseVersion = maxLinkReleaseVersion;
    }
    datasets.addAll(fileRepo.findAll());
    externalLinkList.addAll(externalLinkRepo.findAll());
    for (SpatialViewerFileDataset spatialViewerFileDataset : datasets){
        if(spatialViewerFileDataset.getReleaseVersion() != null){
            if (spatialViewerFileDataset.getReleaseVersion().compareTo(maxReleaseVersion) == EQUALITY_OPERATOR){
                spatialViewerFileDataset.setReleaseVersionDisplay("Recently Released - " + recentlyReleasedDate);
            }
        }else{
            spatialViewerFileDataset.setReleaseVersionDisplay(null);
        }
        fileMap.put(spatialViewerFileDataset.getDlFileId(), spatialViewerFileDataset);
    }

    for(SpatialViewerExternalLinkDataset externalLinkDataset : externalLinkList){
        if(externalLinkDataset.getReleaseVersion() != null){
            if(externalLinkDataset.getReleaseVersion().compareTo(maxReleaseVersion) == EQUALITY_OPERATOR){
                externalLinkDataset.setReleaseVersionDisplay("Recently Released - " + recentlyReleasedDate);
            }
        }else{
            externalLinkDataset.setReleaseVersionDisplay(null);
        }
        linkMap.put(externalLinkDataset.getExternalLink(), externalLinkDataset);
    }
         
    datasetsFinal.addAll(linkMap.values());
    datasetsFinal.addAll(fileMap.values());
    return datasetsFinal;
}

	public List<SpatialViewerFileDataset> getSpatialViewerFileDataset() throws IOException, Exception {
		return fileRepo.findAll();
	}

	public List<SpatialViewerExternalLinkDataset> getSpatialViewerExternalLink() throws IOException, Exception {
		return externalLinkRepo.findAll();
	}

	public List<ESResponse> loadEnterpriseSearch() throws Exception {
		List<ESResponse> responses = new ArrayList<>();
		List<SpatialViewerDataset> datasets = getSpatialViewerDataset();
		String token = env.getProperty("ES_API_TOKEN");
		HttpHeaders headers = new HttpHeaders();
		headers.set("Authorization", "Bearer "+ token);
		headers.setContentType(MediaType.APPLICATION_JSON);
		int chunks = (int) Math.ceil((double) datasets.size() / 100.00);
		for (int i = 0; i < chunks; i++) {
			int beginIndex = i * 100;
			int endIndex;
			if (i == chunks - 1)
				endIndex = datasets.size();
			else
				endIndex = (i * 100) + 100;
			List<SpatialViewerDataset> datasetSlice = datasets.subList(beginIndex, endIndex);
			String json = new ObjectMapper().writeValueAsString(datasetSlice);
			HttpEntity<Object> entity = new HttpEntity<>(json, headers);
			ESResponse[] response = restTemplate.postForObject(enterpriseSearchHost + "/api/as/v1/engines/" + enterpriseSearchEngineName + "/documents",
					entity, ESResponse[].class);
			Collections.addAll(responses, response);
		}
		return responses;
	}

    private void recreateIndex() {
        String indexUrl = elasticsearchHost + "/" + indexName;

        HttpHeaders deleteHeaders = new HttpHeaders();
        deleteHeaders.set("Authorization", "ApiKey " + esApiKey);

        restTemplate.exchange(indexUrl + "?ignore_unavailable=true", HttpMethod.DELETE,
                new HttpEntity<>(deleteHeaders), String.class);

        HttpHeaders createHeaders = new HttpHeaders();
        createHeaders.set("Authorization", "ApiKey " + esApiKey);
        createHeaders.setContentType(MediaType.APPLICATION_JSON);

        String settings = """
        {
          "mappings": {
            "dynamic_templates": [
              { "strings_as_keyword": {
                  "match_mapping_type": "string",
                  "mapping": { "type": "keyword" } } }
            ]
          }
        }""";

        restTemplate.exchange(indexUrl, HttpMethod.PUT,
                new HttpEntity<>(settings, createHeaders), String.class);
    }

    public LoadResult loadElasticsearch() throws Exception {
        List<SpatialViewerDataset> datasets = getSpatialViewerDataset();
        recreateIndex();
        HttpHeaders headers = new HttpHeaders();
        headers.set("Authorization", "ApiKey " + esApiKey);
        headers.setContentType(MediaType.parseMediaType("application/x-ndjson"));
        List<String> errors = new ArrayList<>();
        int indexed = 0;

        ObjectMapper mapper = new ObjectMapper();
        final int batchSize = 500;

        for (int start = 0; start < datasets.size(); start += batchSize) {
            List<SpatialViewerDataset> batch =
                    datasets.subList(start, Math.min(start + batchSize, datasets.size()));

            StringBuilder body = new StringBuilder();
            for (SpatialViewerDataset doc : batch) {
                body.append(mapper.writeValueAsString(
                                Map.of("index", Map.of("_index", indexName, "_id", java.util.UUID.randomUUID().toString()))))
                        .append('\n');
                body.append(mapper.writeValueAsString(doc)).append('\n');
            }

            JsonNode response = restTemplate.postForObject(
                    elasticsearchHost + "/_bulk",
                    new HttpEntity<>(body.toString(), headers),
                    JsonNode.class);

            if (response.path("errors").asBoolean()) {
                for (JsonNode item : response.path("items")) {
                    JsonNode result = item.path("index");
                    if (result.has("error")) {
                        errors.add(result.path("_id").asText() + ": "
                                + result.path("error").path("reason").asText());
                    } else {
                        indexed++;
                    }
                }
            }
        }
        return new LoadResult(indexed, errors.size(), errors);
    }

}
