import Foundation

/// A single local JSON-lines worker. Requests carry IDs because analysis and
/// receipt tracking may finish out of order.
public actor TradeProcess {
    public enum WorkerError: Error, LocalizedError {
        case unavailable(String)
        case invalidResponse
        case requestFailed(String)
        case timedOut
        case stopped

        public var errorDescription: String? {
            switch self {
            case .unavailable(let detail): return detail
            case .invalidResponse: return "交易进程返回了无效数据"
            case .requestFailed(let detail): return detail
            case .timedOut: return "交易进程响应超时，请先检查交易状态"
            case .stopped: return "交易进程已退出，请检查交易状态"
            }
        }
    }

    private let executable: URL
    private let script: URL
    private var process: Process?
    private var input: FileHandle?
    private var output: FileHandle?
    private var outputTask: Task<Void, Never>?
    private var generation: UUID?
    private var buffer = Data()
    private var pending: [String: CheckedContinuation<Data, Error>] = [:]

    public init(executable: URL, script: URL) {
        self.executable = executable
        self.script = script
    }

    public func isRunning() -> Bool { process?.isRunning == true }

    public func start() throws {
        if process?.isRunning == true { return }
        if let generation { workerStopped(generation: generation) }
        guard FileManager.default.isExecutableFile(atPath: executable.path),
              FileManager.default.isReadableFile(atPath: script.path) else {
            throw WorkerError.unavailable("本地交易进程或运行时不存在")
        }
        let worker = Process()
        let workerGeneration = UUID()
        let stdinPipe = Pipe()
        let stdoutPipe = Pipe()
        let stderrPipe = Pipe()
        worker.executableURL = executable
        worker.arguments = [script.path]
        worker.standardInput = stdinPipe
        worker.standardOutput = stdoutPipe
        worker.standardError = stderrPipe
        // Drain diagnostics without putting wallet, RPC or transaction data in logs.
        stderrPipe.fileHandleForReading.readabilityHandler = { handle in
            if handle.availableData.isEmpty { handle.readabilityHandler = nil }
        }
        let stream = AsyncStream<Data>.makeStream()
        stdoutPipe.fileHandleForReading.readabilityHandler = { handle in
            let data = handle.availableData
            if data.isEmpty { handle.readabilityHandler = nil; stream.continuation.finish() }
            else { stream.continuation.yield(data) }
        }
        do { try worker.run() }
        catch {
            stdoutPipe.fileHandleForReading.readabilityHandler = nil
            stderrPipe.fileHandleForReading.readabilityHandler = nil
            throw WorkerError.unavailable("无法启动本地交易进程")
        }
        process = worker
        generation = workerGeneration
        input = stdinPipe.fileHandleForWriting
        output = stdoutPipe.fileHandleForReading
        buffer.removeAll(keepingCapacity: false)
        outputTask = Task.detached { [weak self] in
            for await chunk in stream.stream {
                await self?.receive(chunk, generation: workerGeneration)
            }
            await self?.workerStopped(generation: workerGeneration)
        }
    }

    public func call(method: String, params: [String: Any], timeout: Duration = .seconds(30)) async throws -> Data {
        try start()
        let id = UUID().uuidString
        let payload = try JSONSerialization.data(withJSONObject: ["id": id, "method": method, "params": params])
        guard let input else { throw WorkerError.stopped }
        return try await withCheckedThrowingContinuation { continuation in
            pending[id] = continuation
            do {
                try input.write(contentsOf: payload + Data([0x0a]))
                Task { [weak self] in
                    try? await Task.sleep(for: timeout)
                    await self?.expire(id)
                }
            } catch {
                pending.removeValue(forKey: id)?.resume(throwing: WorkerError.stopped)
            }
        }
    }

    public func stop() {
        outputTask?.cancel()
        output?.readabilityHandler = nil
        try? input?.close()
        if process?.isRunning == true { process?.terminate() }
        if let generation { workerStopped(generation: generation) }
    }

    private func expire(_ id: String) {
        pending.removeValue(forKey: id)?.resume(throwing: WorkerError.timedOut)
    }

    private func receive(_ data: Data, generation: UUID) {
        guard self.generation == generation, !data.isEmpty else { return }
        buffer.append(data)
        while let newline = buffer.firstIndex(of: 0x0a) {
            let line = buffer.prefix(upTo: newline)
            buffer.removeSubrange(...newline)
            guard let object = try? JSONSerialization.jsonObject(with: Data(line)) as? [String: Any],
                  let id = object["id"] as? String,
                  let continuation = pending.removeValue(forKey: id) else { continue }
            if object["ok"] as? Bool == true {
                do { continuation.resume(returning: try JSONSerialization.data(withJSONObject: object["result"] ?? NSNull(), options: [.fragmentsAllowed])) }
                catch { continuation.resume(throwing: WorkerError.invalidResponse) }
            } else {
                let detail = (object["error"] as? [String: Any])?["message"] as? String ?? "交易请求失败"
                continuation.resume(throwing: WorkerError.requestFailed(detail))
            }
        }
        if buffer.count > 4 * 1024 * 1024 {
            buffer.removeAll()
            for continuation in pending.values { continuation.resume(throwing: WorkerError.invalidResponse) }
            pending.removeAll()
        }
    }

    private func workerStopped(generation: UUID) {
        guard self.generation == generation else { return }
        outputTask?.cancel()
        outputTask = nil
        output?.readabilityHandler = nil
        output = nil
        input = nil
        process = nil
        self.generation = nil
        buffer.removeAll()
        for continuation in pending.values { continuation.resume(throwing: WorkerError.stopped) }
        pending.removeAll()
    }
}
