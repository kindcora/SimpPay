package org.simpmc.simppay.util;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

public class HttpUtils {
    // TODO: Recode this for Card to be like banking, utlize Gson
    public static JsonObject getJsonResponse(String url) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) (new URL(url)).openConnection();
            connection.setRequestMethod("GET");
            connection.setRequestProperty("User-Agent", "Mozilla/5.0");
            connection.setDoInput(true);
            connection.setConnectTimeout(7000);
            connection.setReadTimeout(7000);
            int status = connection.getResponseCode();
            if (status == 429 || status >= 500) {
                return null;
            }
            InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            if (stream == null) {
                return null;
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String response = reader.lines().collect(Collectors.joining());
                JsonElement element = JsonParser.parseString(response);
                return element.isJsonObject() ? element.getAsJsonObject() : null;
            }
        } catch (Exception exception) {
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }
}
