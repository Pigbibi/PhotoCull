// ignore: deprecated_member_use
import "package:flutter/material.dart";
import "package:flutter/scheduler.dart";

import "../models/review_models.dart";
import "../services/review_api_client.dart";

typedef PreviewImageBuilder = Widget Function(
  BuildContext context,
  ReviewPhoto photo,
  BoxFit fit,
  int retryEpoch,
  VoidCallback onLoaded,
  VoidCallback onError,
);

/// Grease-pencil ring (Keep) or cross (Reject) with shape + color distinction.
class GreasePencilMark extends StatelessWidget {
  const GreasePencilMark({
    super.key,
    required this.action,
    this.size = 24,
  });

  final String action;
  final double size;

  @override
  Widget build(BuildContext context) {
    final isTrash = action == "trash";
    final color = isTrash ? const Color(0xFFB83A2D) : const Color(0xFF2B6F4C);
    final label = isTrash ? "Reject" : "Keep";
    return Semantics(
      label: label,
      child: CustomPaint(
        size: Size.square(size),
        painter: _GreasePencilPainter(isTrash: isTrash, color: color),
      ),
    );
  }
}

class _GreasePencilPainter extends CustomPainter {
  const _GreasePencilPainter({required this.isTrash, required this.color});

  final bool isTrash;
  final Color color;

  @override
  void paint(Canvas canvas, Size size) {
    final paint = Paint()
      ..color = color
      ..style = PaintingStyle.stroke
      ..strokeWidth = size.width * 0.14
      ..strokeCap = StrokeCap.round;

    final pad = size.width * 0.16;
    if (isTrash) {
      canvas.drawLine(
        Offset(pad, pad),
        Offset(size.width - pad, size.height - pad),
        paint,
      );
      canvas.drawLine(
        Offset(size.width - pad, pad),
        Offset(pad, size.height - pad),
        paint,
      );
    } else {
      canvas.drawOval(
        Rect.fromLTRB(pad, pad, size.width - pad, size.height - pad),
        paint,
      );
    }
  }

  @override
  bool shouldRepaint(covariant _GreasePencilPainter oldDelegate) {
    return oldDelegate.isTrash != isTrash || oldDelegate.color != color;
  }
}

/// Phase 4 native Light Table review screen following docs/design.md.
class LightTableReviewPage extends StatefulWidget {
  const LightTableReviewPage({
    super.key,
    required this.cluster,
    required this.reviewClient,
    this.onConfirmed,
    this.previewImageBuilder,
  });

  final ReviewCluster cluster;
  final ReviewApiClient reviewClient;
  final VoidCallback? onConfirmed;
  final PreviewImageBuilder? previewImageBuilder;

  @override
  State<LightTableReviewPage> createState() => _LightTableReviewPageState();
}

class _LightTableReviewPageState extends State<LightTableReviewPage> {
  late final ReviewSetState _state;
  late final TextEditingController _albumController;
  final Map<String, int> _retryEpochs = <String, int>{};
  bool _submitting = false;
  String? _error;

  @override
  void initState() {
    super.initState();
    _state = ReviewSetState(cluster: widget.cluster);
    _albumController = TextEditingController(text: _state.albumName);
  }

  @override
  void dispose() {
    _albumController.dispose();
    super.dispose();
  }

  void _applyStateSafely(VoidCallback mutate) {
    if (!mounted) return;
    if (SchedulerBinding.instance.schedulerPhase ==
        SchedulerPhase.persistentCallbacks) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (!mounted) return;
        setState(mutate);
      });
      WidgetsBinding.instance.ensureVisualUpdate();
    } else {
      setState(mutate);
    }
  }

  void _markLoaded(String photoId) {
    if (!mounted || _state.loadedPreviewIds.contains(photoId)) return;
    _applyStateSafely(() => _state.markPreviewLoaded(photoId));
  }

  void _markFailed(String photoId) {
    if (!mounted || _state.failedPreviewIds.contains(photoId)) return;
    _applyStateSafely(() => _state.markPreviewFailed(photoId));
  }

  void _retryFailedPreviews() {
    setState(() {
      final failed = _state.failedPreviewIds.toList();
      for (final id in failed) {
        _state.clearPreviewFailure(id);
        _retryEpochs[id] = (_retryEpochs[id] ?? 0) + 1;
      }
      _error = null;
    });
  }

  Future<void> _confirmSet() async {
    if (!_state.canConfirm || _submitting) return;
    setState(() {
      _submitting = true;
      _error = null;
    });
    try {
      await widget.reviewClient.approveCluster(
        clusterId: _state.cluster.id,
        albumName: _albumController.text.trim().isEmpty
            ? _state.cluster.albumName
            : _albumController.text.trim(),
        decisions: Map<String, String>.from(_state.decisions),
      );
      if (!mounted) return;
      widget.onConfirmed?.call();
      Navigator.of(context).pop(true);
    } catch (err) {
      if (!mounted) return;
      setState(() => _error = "Confirm failed: $err");
    } finally {
      if (mounted) {
        setState(() => _submitting = false);
      }
    }
  }

  Widget _buildPreviewImage(ReviewPhoto photo, BoxFit fit, {bool compact = false}) {
    final epoch = _retryEpochs[photo.id] ?? 0;
    final customBuilder = widget.previewImageBuilder;
    if (customBuilder != null) {
      return customBuilder(
        context,
        photo,
        fit,
        epoch,
        () => _markLoaded(photo.id),
        () => _markFailed(photo.id),
      );
    }

    return Image.network(
      widget.reviewClient.previewUri(photo.previewKey).toString(),
      key: ValueKey("${photo.id}:$epoch:${compact ? "thumb" : "large"}"),
      headers: widget.reviewClient.authHeaders,
      fit: fit,
      frameBuilder: (context, child, frame, wasSynchronouslyLoaded) {
        if (wasSynchronouslyLoaded || frame != null) {
          _markLoaded(photo.id);
        }
        return child;
      },
      errorBuilder: (context, _, __) {
        _markFailed(photo.id);
        return Center(
          child: compact
              ? const Icon(Icons.broken_image_outlined, size: 20)
              : Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    const Icon(Icons.broken_image_outlined, size: 32),
                    const SizedBox(height: 6),
                    Text("Preview failed: ${photo.filename}"),
                    const SizedBox(height: 6),
                    OutlinedButton(
                      onPressed: _retryFailedPreviews,
                      child: const Text("Retry Preview"),
                    ),
                  ],
                ),
        );
      },
    );
  }

  Widget _buildLargePhoto(ReviewPhoto photo) {
    return Container(
      color: const Color(0xFF141413),
      alignment: Alignment.center,
      child: InteractiveViewer(
        minScale: 1,
        maxScale: 4,
        child: _buildPreviewImage(photo, BoxFit.contain),
      ),
    );
  }

  Widget _buildFilmStrip() {
    // Render all frames in a burst eagerly inside a horizontal scroll row so
    // offscreen frames still load and never deadlock the Confirm Set gate.
    return SizedBox(
      height: 86,
      child: SingleChildScrollView(
        scrollDirection: Axis.horizontal,
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
        child: Row(
          children: [
            for (var index = 0; index < _state.cluster.photos.length; index++) ...[
              if (index > 0) const SizedBox(width: 8),
              _buildFilmStripTile(index),
            ],
          ],
        ),
      ),
    );
  }

  Widget _buildFilmStripTile(int index) {
    final photo = _state.cluster.photos[index];
    final selected = index == _state.selectedIndex;
    final action = _state.actionFor(photo.id);
    final frameNumber = (index + 1).toString().padLeft(2, "0");

    return GestureDetector(
      onTap: () => setState(() => _state.selectedIndex = index),
      onDoubleTap: () => setState(() => _state.toggleDecision(photo.id)),
      child: Container(
        width: 72,
        height: 70,
        decoration: BoxDecoration(
          border: Border.all(
            color: selected
                ? Theme.of(context).colorScheme.primary
                : Colors.grey.shade500,
            width: selected ? 2.5 : 1,
          ),
          borderRadius: BorderRadius.circular(6),
        ),
        child: ClipRRect(
          borderRadius: BorderRadius.circular(4),
          child: Stack(
            fit: StackFit.expand,
            children: [
              _buildPreviewImage(photo, BoxFit.cover, compact: true),
              Positioned(
                left: 4,
                top: 2,
                child: DecoratedBox(
                  decoration: const BoxDecoration(color: Color(0xAA000000)),
                  child: Padding(
                    padding: const EdgeInsets.symmetric(horizontal: 3),
                    child: Text(
                      frameNumber,
                      style: const TextStyle(color: Colors.white, fontSize: 10),
                    ),
                  ),
                ),
              ),
              Positioned(
                right: 4,
                bottom: 4,
                child: GreasePencilMark(action: action, size: 18),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildDecisionPanel(ReviewPhoto photo) {
    final action = _state.actionFor(photo.id);
    final scoreText = photo.aiScore != null ? photo.aiScore!.toStringAsFixed(1) : "—";

    return Padding(
      padding: const EdgeInsets.all(12),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        mainAxisSize: MainAxisSize.min,
        children: [
          Row(
            children: [
              GreasePencilMark(action: action, size: 22),
              const SizedBox(width: 8),
              Expanded(
                child: Text(
                  photo.filename,
                  overflow: TextOverflow.ellipsis,
                  style: Theme.of(context).textTheme.titleSmall,
                ),
              ),
              Text("AI: $scoreText"),
            ],
          ),
          if (photo.aiReason.isNotEmpty) ...[
            const SizedBox(height: 6),
            Text(photo.aiReason, style: Theme.of(context).textTheme.bodySmall),
          ],
          const SizedBox(height: 10),
          TextField(
            controller: _albumController,
            decoration: const InputDecoration(
              labelText: "Album",
              isDense: true,
              border: OutlineInputBorder(),
            ),
          ),
          if (_state.failedCount > 0) ...[
            const SizedBox(height: 8),
            Row(
              children: [
                Expanded(
                  child: Text(
                    "${_state.failedCount} preview(s) failed to load.",
                    style: TextStyle(color: Theme.of(context).colorScheme.error),
                  ),
                ),
                TextButton(
                  onPressed: _retryFailedPreviews,
                  child: const Text("Retry"),
                ),
              ],
            ),
          ],
          if (_error != null) ...[
            const SizedBox(height: 6),
            Text(_error!, style: TextStyle(color: Theme.of(context).colorScheme.error)),
          ],
          const SizedBox(height: 10),
          Row(
            children: [
              Expanded(
                child: OutlinedButton(
                  onPressed: () => setState(() => _state.setDecision(photo.id, "keep")),
                  child: const Text("Keep"),
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: OutlinedButton(
                  onPressed: () => setState(() => _state.setDecision(photo.id, "trash")),
                  child: const Text("Reject"),
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          FilledButton(
            onPressed: _state.canConfirm && !_submitting ? _confirmSet : null,
            child: Text(
              _state.canConfirm
                  ? (_submitting ? "Confirming..." : "Confirm Set")
                  : "Loading previews (${_state.loadedCount}/${_state.cluster.photos.length})",
            ),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final photo = _state.selectedPhoto;
    final bg = Theme.of(context).brightness == Brightness.dark
        ? const Color(0xFF1C1C1B)
        : const Color(0xFFF2F2F0);

    return Scaffold(
      backgroundColor: bg,
      appBar: AppBar(
        backgroundColor: bg,
        title: Text(_state.cluster.title),
      ),
      body: photo == null
          ? const Center(child: Text("No frames in this burst set."))
          : LayoutBuilder(
              builder: (context, constraints) {
                if (constraints.maxWidth >= 760) {
                  return Row(
                    children: [
                      Expanded(
                        child: Column(
                          children: [
                            Expanded(child: _buildLargePhoto(photo)),
                            _buildFilmStrip(),
                          ],
                        ),
                      ),
                      SizedBox(
                        width: 320,
                        child: SingleChildScrollView(child: _buildDecisionPanel(photo)),
                      ),
                    ],
                  );
                }
                return Column(
                  children: [
                    Expanded(child: _buildLargePhoto(photo)),
                    _buildFilmStrip(),
                    _buildDecisionPanel(photo),
                  ],
                );
              },
            ),
    );
  }
}
