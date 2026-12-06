import "package:flutter/material.dart";

import "models/photo_models.dart";
import "services/photo_source.dart";
import "services/execution_pipeline.dart";
import "services/review_api_client.dart";
import "widgets/light_table_review_page.dart";
import "services/scan_pipeline.dart";
import "services/target_uploader.dart";
import "services/worker_api_client.dart";

void main() {
  runApp(const PhotoCullMobileApp());
}

class PhotoCullMobileApp extends StatelessWidget {
  const PhotoCullMobileApp({super.key});


  Future<void> _runExecute() async {
    final baseUrl = _workerUrlController.text.trim();
    final token = _tokenController.text.trim();
    final deviceId = _deviceIdController.text.trim();
    final targetToken = _targetTokenController.text.trim();
    if (baseUrl.isEmpty || token.isEmpty || deviceId.isEmpty) {
      setState(() => _status = "Worker URL, processor token, and device ID are required.");
      return;
    }

    setState(() {
      _running = true;
      _status = "Executing approved clusters for this device...";
    });

    final client = WorkerApiClient(baseUrl: baseUrl, processorToken: token);
    try {
      final uploaders = <TargetProvider, TargetUploader>{
        if (targetToken.isNotEmpty)
          TargetProvider.onedrive: OneDriveUploader(accessToken: targetToken),
        if (targetToken.isNotEmpty)
          TargetProvider.gphotos: GooglePhotosUploader(accessToken: targetToken),
      };
      final executor = MobileExecutionPipeline(
        source: PhotoManagerSource(),
        workerClient: client,
        deviceId: deviceId,
        uploaders: uploaders,
      );
      final summary = await executor.executeApproved();
      setState(() {
        _status =
            "Executed ${summary.processedClusters} clusters: ${summary.uploadedPhotos} uploaded, ${summary.trashedPhotos} trashed, ${summary.failedPhotos} failed.";
      });
    } catch (err) {
      setState(() => _status = "Execution failed: $err");
    } finally {
      client.close();
      if (mounted) {
        setState(() => _running = false);
      }
    }
  }


  Future<void> _openLightTable() async {
    final baseUrl = _workerUrlController.text.trim();
    final cookie = _sessionCookieController.text.trim();
    if (baseUrl.isEmpty || cookie.isEmpty) {
      setState(() => _status = "Worker URL and review session cookie are required to open Light Table.");
      return;
    }

    setState(() {
      _running = true;
      _status = "Loading pending burst sets...";
    });

    final client = ReviewApiClient(baseUrl: baseUrl, sessionCookie: cookie);
    try {
      final pending = await client.fetchPendingClusters();
      if (!mounted) return;
      if (pending.isEmpty) {
        setState(() => _status = "No pending burst sets waiting for review.");
        client.close();
        return;
      }
      await Navigator.of(context).push(
        MaterialPageRoute<void>(
          builder: (_) => LightTableReviewPage(
            cluster: pending.first,
            apiClient: client,
            onConfirmed: () => Navigator.of(context).pop(),
          ),
        ),
      );
      client.close();
      if (mounted) {
        setState(() => _status = "Returned from Light Table review.");
      }
    } catch (err) {
      client.close();
      if (mounted) {
        setState(() => _status = "Failed to load Light Table: $err");
      }
    } finally {
      if (mounted) {
        setState(() => _running = false);
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: "PhotoCull Mobile",
      themeMode: ThemeMode.system,
      theme: ThemeData(
        useMaterial3: true,
        colorScheme: ColorScheme.fromSeed(
          seedColor: const Color(0xFF6B7280),
          brightness: Brightness.light,
        ),
      ),
      darkTheme: ThemeData(
        useMaterial3: true,
        colorScheme: ColorScheme.fromSeed(
          seedColor: const Color(0xFF6B7280),
          brightness: Brightness.dark,
        ),
      ),
      home: const ScanHomePage(),
    );
  }
}

class ScanHomePage extends StatefulWidget {
  const ScanHomePage({super.key});

  @override
  State<ScanHomePage> createState() => _ScanHomePageState();
}

class _ScanHomePageState extends State<ScanHomePage> {
  final _workerUrlController = TextEditingController();
  final _tokenController = TextEditingController();
  final _deviceIdController = TextEditingController(text: "mobile-device-1");
  final _targetTokenController = TextEditingController();
  final _sessionCookieController = TextEditingController();

  TargetProvider _targetProvider = TargetProvider.onedrive;
  bool _running = false;
  String _status = "Configure Worker URL and processor token to scan recent bursts.";

  @override
  void dispose() {
    _workerUrlController.dispose();
    _tokenController.dispose();
    _deviceIdController.dispose();
    _targetTokenController.dispose();
    _sessionCookieController.dispose();
    super.dispose();
  }

  Future<void> _runScan() async {
    final baseUrl = _workerUrlController.text.trim();
    final token = _tokenController.text.trim();
    final deviceId = _deviceIdController.text.trim();
    if (baseUrl.isEmpty || token.isEmpty || deviceId.isEmpty) {
      setState(() => _status = "Worker URL, processor token, and device ID are required.");
      return;
    }

    setState(() {
      _running = true;
      _status = "Scanning recent photos and clustering bursts...";
    });

    final client = WorkerApiClient(baseUrl: baseUrl, processorToken: token);
    try {
      final pipeline = MobileScanPipeline(
        source: PhotoManagerSource(),
        workerClient: client,
        deviceId: deviceId,
      );
      final summary = await pipeline.scanAndSubmit(targetProvider: _targetProvider);
      setState(() {
        _status =
            "Scanned ${summary.scannedPhotos} photos, formed ${summary.formedClusters} clusters, submitted ${summary.submittedClusters} clusters (${summary.submittedPhotos} photos).";
      });
    } catch (err) {
      setState(() => _status = "Scan failed: $err");
    } finally {
      client.close();
      if (mounted) {
        setState(() => _running = false);
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text("PhotoCull Mobile")),
      body: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          TextField(
            controller: _workerUrlController,
            decoration: const InputDecoration(
              labelText: "Worker Base URL",
              hintText: "https://photocull.example.workers.dev",
            ),
            keyboardType: TextInputType.url,
          ),
          const SizedBox(height: 12),
          TextField(
            controller: _tokenController,
            decoration: const InputDecoration(labelText: "Processor Token"),
            obscureText: true,
          ),
          const SizedBox(height: 12),
          TextField(
            controller: _deviceIdController,
            decoration: const InputDecoration(labelText: "Device ID"),
          ),
          const SizedBox(height: 12),
          TextField(
            controller: _targetTokenController,
            decoration: const InputDecoration(
              labelText: "Target Cloud Access Token (optional for Local Only)",
            ),
            obscureText: true,
          ),
          const SizedBox(height: 12),
          TextField(
            controller: _sessionCookieController,
            decoration: const InputDecoration(
              labelText: "Review Session Cookie (for Light Table)",
            ),
            obscureText: true,
          ),
          const SizedBox(height: 16),
          SegmentedButton<TargetProvider>(
            segments: const [
              ButtonSegment(value: TargetProvider.onedrive, label: Text("OneDrive")),
              ButtonSegment(value: TargetProvider.gphotos, label: Text("Google Photos")),
              ButtonSegment(value: TargetProvider.none, label: Text("Local Only")),
            ],
            selected: {_targetProvider},
            onSelectionChanged: (selection) {
              setState(() => _targetProvider = selection.first);
            },
          ),
          const SizedBox(height: 20),
          FilledButton(
            onPressed: _running ? null : _runScan,
            child: Text(_running ? "Working..." : "Scan & Submit Bursts"),
          ),
          const SizedBox(height: 10),
          OutlinedButton(
            onPressed: _running ? null : _runExecute,
            child: const Text("Execute Approved Clusters"),
          ),
          const SizedBox(height: 10),
          OutlinedButton(
            onPressed: _running ? null : _openLightTable,
            child: const Text("Open Light Table Review"),
          ),
          const SizedBox(height: 16),
          Text(_status),
        ],
      ),
    );
  }
}
