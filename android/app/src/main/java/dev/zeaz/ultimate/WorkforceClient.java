package dev.zeaz.ultimate;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Read-only client for the gateway's tenant-scoped zWorkforce summary. */
public final class WorkforceClient {
    private static final int MAX_RESPONSE_BYTES = 131072;

    private WorkforceClient() {}

    public static String fetchSummary(String endpoint, String sessionToken) throws Exception {
        URL url = new URL(endpoint.replaceAll("/+$", "") + "/v1/workforce/snapshot");
        if (!"https".equalsIgnoreCase(url.getProtocol()) || url.getHost().isEmpty()
                || url.getUserInfo() != null || (url.getPort() != -1 && url.getPort() != 443)
                || !"/v1/workforce/snapshot".equals(url.getPath())
                || url.getQuery() != null || url.getRef() != null) {
            throw new IllegalArgumentException("A valid HTTPS gateway origin is required");
        }
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(10000);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Authorization", "Bearer " + sessionToken);
            connection.setRequestProperty("Accept", "application/json");
            int status = connection.getResponseCode();
            if (status == 401) throw new IllegalStateException("Gateway authentication failed");
            if (status == 503) throw new IllegalStateException("zWorkforce is not configured on the gateway");
            if (status < 200 || status >= 300) throw new IllegalStateException("zWorkforce summary unavailable");
            try (InputStream stream = connection.getInputStream()) {
                // InputStream.readNBytes needs API 33; the app supports API 28.
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int count;
                while ((count = stream.read(chunk)) != -1) {
                    body.write(chunk, 0, count);
                    if (body.size() > MAX_RESPONSE_BYTES) throw new IllegalStateException("Summary response too large");
                }
                return format(new JSONObject(new String(body.toByteArray(), StandardCharsets.UTF_8)));
            }
        } finally {
            connection.disconnect();
        }
    }

    private static String format(JSONObject payload) {
        JSONObject overview = payload.optJSONObject("overview");
        JSONArray agents = payload.optJSONArray("agents");
        JSONArray tasks = payload.optJSONArray("tasks");
        if (overview == null || agents == null || tasks == null) {
            throw new IllegalStateException("Invalid zWorkforce summary");
        }
        StringBuilder result = new StringBuilder("READ-ONLY ZWORKFORCE STATUS\n\n");
        result.append("Tasks: ")
                .append(overview.optInt("active_tasks")).append(" active · ")
                .append(overview.optInt("queued_tasks")).append(" queued · ")
                .append(overview.optInt("dead_letter_tasks")).append(" dead-letter\n")
                .append("Last 24 hours: ").append(overview.optInt("tasks_24h"))
                .append(" tasks · ").append(overview.optDouble("success_rate"))
                .append("% succeeded\n\nAgents (showing up to 50):\n");
        for (int i = 0; i < agents.length(); i++) {
            JSONObject agent = agents.optJSONObject(i);
            if (agent == null) continue;
            result.append("• ").append(agent.optString("name", agent.optString("id", "Agent")))
                    .append(" · ").append(agent.optString("department", "general"))
                    .append(" · ").append(agent.optBoolean("enabled") ? "enabled" : "disabled")
                    .append('\n');
        }
        result.append("\nRecent task statuses (prompts and results omitted):\n");
        for (int i = 0; i < tasks.length(); i++) {
            JSONObject task = tasks.optJSONObject(i);
            if (task == null) continue;
            result.append("• ").append(task.optString("agent_id", "agent"))
                    .append(" · ").append(task.optString("status", "unknown"))
                    .append(" · ").append(task.optString("tier", "—"))
                    .append('\n');
        }
        return result.toString().trim();
    }
}
