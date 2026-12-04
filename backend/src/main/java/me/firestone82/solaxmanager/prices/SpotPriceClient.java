package me.firestone82.solaxmanager.prices;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.util.List;
import java.util.Optional;

/**
 * Quarter-hour prices from spotovaelektrina.cz ({@code /api/v1/price/get-prices-json-qh}).
 * No key needed.
 */
public class SpotPriceClient implements PriceSource {

    private static final Logger log = LoggerFactory.getLogger(SpotPriceClient.class);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Response(List<Slot> hoursToday, List<Slot> hoursTomorrow) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Slot(int hour, int minute,
                @JsonProperty("priceCZK") double priceCzk,
                @JsonProperty("priceEur") @JsonAlias("priceEUR") Double priceEur,
                String level) {
    }

    private final RestClient http;

    public SpotPriceClient(PriceProperties properties, RestClient.Builder builder) {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(properties.timeout())
                .proxy(ProxySelector.getDefault())
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(properties.timeout());

        this.http = builder.clone()
                .baseUrl(properties.baseUrl().replaceAll("/+$", ""))
                .requestFactory(factory)
                .build();
    }

    @Override
    public Optional<RawPrices> fetch() {
        try {
            Response response = http.get().uri("/api/v1/price/get-prices-json-qh").retrieve().body(Response.class);

            if (response == null || response.hoursToday() == null) {
                log.warn("Prices | empty response");
                return Optional.empty();
            }

            return Optional.of(new RawPrices(map(response.hoursToday()), map(response.hoursTomorrow())));
        } catch (RestClientException e) {
            log.warn("Prices | request failed: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private static List<RawSlot> map(List<Slot> slots) {
        if (slots == null) {
            return List.of();
        }
        return slots.stream().map(s -> new RawSlot(s.hour(), s.minute(), s.priceCzk(), s.priceEur(), s.level())).toList();
    }
}
