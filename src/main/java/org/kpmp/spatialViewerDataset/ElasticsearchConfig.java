package org.kpmp.spatialViewerDataset;

import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;
import org.springframework.boot.restclient.RestTemplateBuilder;


@Configuration
public class ElasticsearchConfig {

    @Bean(name = "esRestTemplate")
    public RestTemplate esRestTemplate(RestTemplateBuilder builder, SslBundles sslBundles) {
        return builder.sslBundle(sslBundles.getBundle("es")).build();
    }
}