import Foundation

public enum ServerHealthChecker {
    private struct HealthResponse: Decodable {
        let ok: Bool?
        let mqtt: Bool?
        let pendingAlerts: Int?
    }

    public static func check(serverBaseUrl: String) async -> ServerHealthResult {
        let trimmed = serverBaseUrl.trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard !trimmed.isEmpty,
              let url = URL(string: "\(trimmed)/health"),
              let scheme = url.scheme?.lowercased(),
              scheme == "http" || scheme == "https"
        else {
            return ServerHealthResult(reachable: false, error: "请先填写有效的服务器 http(s) 地址")
        }

        let started = Date()
        var request = URLRequest(url: url)
        request.httpMethod = "GET"
        request.timeoutInterval = 8
        request.setValue("application/json", forHTTPHeaderField: "Accept")

        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            let latencyMs = max(1, Int(Date().timeIntervalSince(started) * 1000))
            guard let http = response as? HTTPURLResponse else {
                return ServerHealthResult(reachable: false, latencyMs: latencyMs, error: "无效响应")
            }
            guard (200...299).contains(http.statusCode) else {
                return ServerHealthResult(reachable: false, latencyMs: latencyMs, error: "HTTP \(http.statusCode)")
            }
            let decoded = try? JSONDecoder().decode(HealthResponse.self, from: data)
            return ServerHealthResult(
                reachable: decoded?.ok ?? true,
                mqttConnected: decoded?.mqtt ?? false,
                pendingAlerts: max(0, decoded?.pendingAlerts ?? 0),
                latencyMs: latencyMs
            )
        } catch {
            let latencyMs = max(1, Int(Date().timeIntervalSince(started) * 1000))
            return ServerHealthResult(
                reachable: false,
                latencyMs: latencyMs,
                error: String(error.localizedDescription.prefix(80))
            )
        }
    }
}
