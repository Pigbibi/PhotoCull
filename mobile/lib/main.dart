// ignore: deprecated_member_use
import "package:flutter/material.dart";

import "models/photo_models.dart";
import "services/execution_pipeline.dart";
import "services/photo_source.dart";
import "services/review_api_client.dart";
import "services/scan_pipeline.dart";
import "services/target_uploader.dart";
import "services/worker_api_client.dart";
import "widgets/light_table_review_page.dart";

void main() {
  runApp(const PhotoCullMobileApp());
}

class PhotoCullMobileApp extends StatelessWidget {
  const PhotoCullMobileApp({super.key});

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
  final _oneDriveTokenController = TextEditingController();
  final _gphotosTokenController = TextEditingController();
  final _sessionCookieController = TextEditingController();

  TargetProvider _targetProvider = TargetProvider.onedrive;
  bool _running = false;
  String _status = "Configure Worker URL and processor token to scan recent bursts.";

  @override
  void dispose() {
    _workerUrlController.dispose();
    _tokenController.dispose();
    _deviceIdController.dispose();
    _oneDriveTokenController.dispose();
    _gphotosTokenController.dispose();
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
      if (!mounted) return;
      setState(() {
        _status =
            "Scanned ${summary.scannedPhotos} photos, formed ${summary.formedClusters} clusters, submitted ${summary.submittedClusters} clusters (${summary.submittedPhotos} photos), skipped ${summary.skippedPhotos}, failed ${summary.failedClusters}.";
      });
    } catch (err) {
      if (!mounted) return;
      setState(() => _status = "Scan failed: $err");
    } finally {
      client.close();
      if (mounted) {
        setState(() => _running = false);
      }
    }
  }

  Future<void> _runExecute() async {
    final baseUrl = _workerUrlController.text.trim();
    final token = _tokenController.text.trim();
    final deviceId = _deviceIdController.text.trim();
    final oneDriveToken = _oneDriveTokenController.text.trim();
    final gphotosToken = _gphotosTokenController.text.trim();
    if (baseUrl.isEmpty || token.isEmpty || deviceId.isEmpty) {
      setState(() => _status = "Worker URL, processor token, and device ID are required.");
      return;
    }

    setState(() {
      _running = true;
      _status = "Fetching approved clusters and executing uploads/trash...";
    });

    final client = WorkerApiClient(baseUrl: baseUrl, processorToken: token);
    final uploaders = <TargetProvider, TargetUploader>{};
    if (oneDriveToken.isNotEmpty) {
      uploaders[TargetProvider.onedrive] = OneDriveUploader(accessToken: oneDriveToken);
    }
    if (gphotosToken.isNotEmpty) {
      uploaders[TargetProvider.gphotos] = GooglePhotosUploader(accessToken: gphotosToken);
    }

    try {
      final pipeline = MobileExecutionPipeline(
        source: PhotoManagerSource(),
        workerClient: client,
        deviceId: deviceId,
        uploaders: uploaders,
      );
      final summary = await pipeline.executeApproved();
      if (!mounted) return;
      setState(() {
        _status =
            "Executed ${summary.processedClusters} clusters: uploaded ${summary.uploadedPhotos}, trashed ${summary.trashedPhotos}, failed ${summary.failedPhotos}, report errors ${summary.reportFailures}.";
      });
    } catch (err) {
      if (!mounted) return;
      setState(() => _status = "Execution failed: $err");
    } finally {
      client.close();
      for (final uploader in uploaders.values) {
        uploader.close();
      }
      if (mounted) {
        setState(() => _running = false);
      }
    }
  }

  Future<void> _openLightTable() async {
    final baseUrl = _workerUrlController.text.trim();
    final cookie = _sessionCookieController.text.trim();
    if (baseUrl.isEmpty || cookie.isEmpty) {
      setState(() => _status = "Worker URL and session cookie are required to open Light Table.");
      return;
    }

    setState(() {
      _running = true;
      _status = "Loading pending burst sets for review...";
    });

    final reviewClient = ReviewApiClient(baseUrl: baseUrl, sessionCookie: cookie);
    try {
      final pending = await reviewClient.fetchPendingClusters();
      if (!mounted) return;
      if (pending.isEmpty) {
        setState(() => _status = "No pending burst sets to review.");
        return;
      }

      setState(() => _running = false);
      final confirmed = await Navigator.of(context).push<bool>(
        MaterialPageRoute(
          builder: (_) => LightTableReviewPage(
            cluster: pending.first,
            reviewClient: reviewClient,
          ),
        ),
      );
      if (!mounted) return;
      if (confirmed == true) {
        setState(() => _status = "Confirmed burst set ${pending.first.title}.");
      }
    } catch (err) {
      if (!mounted) return;
      setState(() => _status = "Review load failed: $err");
    } finally {
      reviewClient.close();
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
            controller: _oneDriveTokenController,
            decoration: const InputDecoration(
              labelText: "OneDrive Access Token (optional, for execute)",
            ),
            obscureText: true,
          ),
          const SizedBox(height: 12),
          TextField(
            controller: _gphotosTokenController,
            decoration: const InputDecoration(
              labelText: "Google Photos Access Token (optional, for execute)",
            ),
            obscureText: true,
          ),
          const SizedBox(height: 12),
          TextField(
            controller: _sessionCookieController,
            decoration: const InputDecoration(
              labelText: "Review Session Cookie (optional, for Light Table)",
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
            onPressed: _running ? null : _openLightTable,
            child: const Text("Open Light Table Review"),
          ),
          const SizedBox(height: 10),
          OutlinedButton(
            onPressed: _running ? null : _runExecute,
            child: const Text("Execute Approved Clusters"),
          ),
          const SizedBox(height: 16),
          Text(_status),
        ],
      ),
    );
  }
}
