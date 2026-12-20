package edu.fudan.campus.common.security;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.core.env.Environment;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

public class CampusHttp {
    private final Tokens tokens;
    private final Environment env;
    private final RestClient client;

    public CampusHttp(Tokens tokens, Environment env) {
        this.tokens = tokens;
        this.env = env;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(5000);
        client = RestClient.builder().requestFactory(factory).build();
    }

    public JsonNode call(String target, HttpMethod method, String path, Object body) {
        String url = env.getProperty("campus." + target + ".url", "http://" + target + ":808" + target.charAt(1));
        var request = client.method(method).uri(url + path).headers(h -> h.setBearerAuth(tokens.internal(target)));
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).body(body);
        JsonNode response = request.retrieve().body(JsonNode.class);
        if (response == null || response.path("code").asInt(-1) != 0 || !response.hasNonNull("data"))
            throw new org.springframework.web.client.RestClientException("内部服务响应不完整");
        return response.get("data");
    }
}
