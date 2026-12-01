import Foundation
import XCTest
@testable import AlertCore

final class TradeProcessTests: XCTestCase {
    func testWorkerMatchesRepliesToConcurrentRequests() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let script = directory.appendingPathComponent("worker.sh")
        let source = #"""
        while IFS= read -r line; do
          id=$(printf '%s' "$line" | sed -E 's/.*"id"[[:space:]]*:[[:space:]]*"([^"]+)".*/\1/')
          printf '{"id":"%s","ok":true,"result":{"value":7}}\n' "$id"
        done
        """#
        try source.write(to: script, atomically: true, encoding: .utf8)
        let worker = TradeProcess(executable: URL(fileURLWithPath: "/bin/sh"), script: script)
        async let first = worker.call(method: "analyze", params: ["index": 1])
        async let second = worker.call(method: "analyze", params: ["index": 2])
        for data in try await [first, second] {
            let value = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Int])
            XCTAssertEqual(value["value"], 7)
        }
        await worker.stop()
    }

    func testWorkerExitFailsPendingRequest() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let script = directory.appendingPathComponent("worker.sh")
        try "exit 0\n".write(to: script, atomically: true, encoding: .utf8)
        let worker = TradeProcess(executable: URL(fileURLWithPath: "/bin/sh"), script: script)
        do {
            _ = try await worker.call(method: "analyze", params: [:], timeout: .seconds(2))
            XCTFail("worker exit must fail the request")
        } catch {
            XCTAssertNotNil(error.localizedDescription)
        }
        await worker.stop()
    }

    func testSplitFinalResponseIsReadBeforeWorkerExit() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let script = directory.appendingPathComponent("worker.sh")
        let source = #"""
        IFS= read -r line
        id=$(printf '%s' "$line" | sed -E 's/.*"id"[[:space:]]*:[[:space:]]*"([^"]+)".*/\1/')
        printf '{"id":"%s",' "$id"
        sleep 0.05
        printf '"ok":true,"result":{"value":7}}\n'
        """#
        try source.write(to: script, atomically: true, encoding: .utf8)
        let worker = TradeProcess(executable: URL(fileURLWithPath: "/bin/sh"), script: script)
        let data = try await worker.call(method: "analyze", params: [:], timeout: .seconds(2))
        let value = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Int])
        XCTAssertEqual(value["value"], 7)
        await worker.stop()
    }
}
