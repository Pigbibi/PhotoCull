import "package:flutter/material.dart";

import "../models/review_models.dart";
import "../services/review_api_client.dart";

/// Contact-sheet grease-pencil mark: wax ring for keep, cross for reject.
/// Differs in both shape and color per docs/design.md.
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
    final isKeep = action != "trash";
    return Semantics(
      label: isKeep ? "Keep" : "Reject",
      child: CustomPaint(
        size: Size.square(size),
        painter: _GreasePencilPainter(isKeep: isKeep),
      ),
    );
  }
}

class _GreasePencilPainter extends CustomPainter {
  const _GreasePencilPainter({required this.isKeep});
  final bool isKeep;

  @override
  void paint(Canvas canvas, Size size) {
    final paint = Paint()
      ..style = PaintingStyle.stroke
      ..strokeWidth = 2.6
      ..strokeCap = StrokeCap.round
      ..color = isKeep ? const Color(0xFF2E7D32) : const Color(0xFFC62828);

    if (isKeep) {
      canvas.drawCircle(
        Offset(size.width / 2, size.height / 2),
        size.width * 0.36,
        paint,
      );
    } else {
      final pad = size.width * 0.22;
      canvas.drawLine(Offset(pad, pad), Offset(size.width - pad, size.height - pad), paint);
      canvas.drawLine(Offset(size.width - pad, pad), Offset(pad, size.height - pad), paint);
    }
  }

  @override
  bool shouldRepaint(covariant _GreasePencilPainter oldDelegate) =>
      oldDelegate.isKeep != isKeep;
}

/// Neutral-grey light table for reviewing one burst set at a time.
class LightTableReviewPage extends StatefulWidget {
  const LightTableReviewPage({
    super.key,
    required this.cluster,
    required this.apiClient,
    this.onConfirmed,
  });

  final ReviewCluster cluster;
  final ReviewApiClient apiClient;
  final VoidCallback? onConfirmed;

  @override
  State<LightTableReviewPage> createState() => _LightTableReviewPageState();
}

class _LightTableReviewPageState extends State<LightTableReviewPage> {
  late ReviewSetState _state;
  late TextEditingController _albumController;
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

  Future<void> _confirmSet() async {
    if (!_state.canConfirm || _submitting) return;
    setState(() {
      _submitting = true;
      _error = null;
    });
    try {
      await widget.apiClient.approveCluster(
        clusterId: _state.cluster.id,
        albumName: _albumController.text.trim().isEmpty
            ? _state.cluster.albumName
            : _albumController.text.trim(),
        decisions: _state.decisions,
      );
      widget.onConfirmed?.call();
    } catch (err) {
      setState(() => _error = err.toString());
    } finally {
      if (mounted) {
        setState(() => _submitting = false);
      }
    }
  }

  Widget _buildLargePhoto(ReviewPhoto photo) {
    final uri = widget.apiClient.previewUri(photo.previewKey);
    return Container(
      color: Theme.of(context).brightness == Brightness.dark
          ? const Color(0xFF161615)
          : const Color(0xFFE7E7E4),
      alignment: Alignment.center,
      child: InteractiveViewer(
        minScale: 1,
        maxScale: 4,
        child: Image.network(
          uri.toString(),
          headers: widget.apiClient.authHeaders,
          fit: BoxFit.contain,
          frameBuilder: (context, child, frame, wasSynchronouslyLoaded) {
            if ((wasSynchronouslyLoaded || frame != null) &&
                !_state.loadedPreviewIds.contains(photo.id)) {
              WidgetsBinding.instance.addPostFrameCallback((_) {
                if (mounted) {
                  setState(() => _state.markPreviewLoaded(photo.id));
                }
              });
            }
            return child;
          },
          errorBuilder: (context, error, stackTrace) => const Center(
            child: Text("Preview unavailable"),
          ),
        ),
      ),
    );
  }

  Widget _buildFilmStrip() {
    return SizedBox(
      height: 88,
      child: ListView.separated(
        scrollDirection: Axis.horizontal,
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
        itemCount: _state.cluster.photos.length,
        separatorBuilder: (_, __) => const SizedBox(width: 8),
        itemBuilder: (context, index) {
          final photo = _state.cluster.photos[index];
          final action = _state.actionFor(photo.id);
          final selected = index == _state.selectedIndex;
          final frameNumber = (index + 1).toString().padLeft(2, "0");

          return Semantics(
            label: "Frame $frameNumber, ${photo.filename}, ${action == "trash" ? "Reject" : "Keep"}",
            selected: selected,
            button: true,
            child: GestureDetector(
              onTap: () => setState(() => _state.selectedIndex = index),
              child: Container(
                width: 72,
                decoration: BoxDecoration(
                  border: Border.all(
                    color: selected
                        ? Theme.of(context).colorScheme.onSurface
                        : Colors.grey.shade500,
                    width: selected ? 2 : 1,
                  ),
                ),
                child: Stack(
                  fit: StackFit.expand,
                  children: [
                    Image.network(
                      widget.apiClient.previewUri(photo.previewKey).toString(),
                      headers: widget.apiClient.authHeaders,
                      fit: BoxFit.cover,
                      frameBuilder: (context, child, frame, wasSynchronouslyLoaded) {
                        if ((wasSynchronouslyLoaded || frame != null) &&
                            !_state.loadedPreviewIds.contains(photo.id)) {
                          WidgetsBinding.instance.addPostFrameCallback((_) {
                            if (mounted) {
                              setState(() => _state.markPreviewLoaded(photo.id));
                            }
                          });
                        }
                        return child;
                      },
                    ),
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
        },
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
