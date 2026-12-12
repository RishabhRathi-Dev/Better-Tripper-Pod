"""Summarize sampled real-native publications; never claim Bluetooth or unsampled-event coverage."""
import argparse
from collections import Counter
import json
from pathlib import Path


def summarize(path):
    data = path.read_bytes()
    text = data.decode('utf-16' if data.startswith((b'\xff\xfe', b'\xfe\xff')) else 'utf-8-sig')
    samples = [json.loads(line.split('native_stream_sample=', 1)[1])
               for line in text.splitlines() if 'native_stream_sample=' in line]
    reports = [json.loads(line.split('INSTRUMENTATION_RESULT: report=', 1)[1])
               for line in text.splitlines() if 'INSTRUMENTATION_RESULT: report=' in line]
    if not reports:
        reports = [json.loads(line) for line in text.splitlines()
                   if line.startswith('{"schema":') and '"mode":"native-stream-audit"' in line]
    if not samples:
        raise ValueError('No real-native samples in transcript')
    states, pairs, steps, failures = Counter(), [], set(), []
    matched, mismatched, attached_samples, guiding_samples = 0, 0, 0, 0
    previous = None
    for sample in samples:
        wire = sample['wire']
        seq = wire['sequence']
        if previous is not None and seq <= previous:
            failures.append(f'Non-increasing sampled source sequence {seq}')
        previous = seq
        observed = wire['sourceElapsedRealtimeNanos'] // 1_000_000
        if observed > sample['receivedNanos'] // 1_000_000 or observed > sample['sampleElapsedMillis']:
            failures.append(f'Future observation at {seq}')
        current = wire.get('current')
        if current and 'index' in current:
            steps.add((current['index'], current.get('drawable'), current.get('type'), current.get('side')))
        consumer = sample.get('consumer')
        if consumer is None:
            continue
        attached_samples += consumer.get('generation') is not None
        guiding_samples += consumer.get('current') is not None
        if 'sourceSequence' in consumer:
            if consumer['sourceSequence'] == seq:
                matched += 1
            else:
                mismatched += 1
        states[f"{consumer['phase']}:{consumer['reason']}"] += 1
        pair = [consumer['current'], consumer['following']]
        if not pairs or pairs[-1]['pair'] != pair:
            pairs.append({'sequence': seq, 'pair': pair, 'meters': consumer['meters']})
        if consumer.get('sourceSequence') == seq and consumer['current'] is not None:
            if consumer['deadlineMillis'] != observed + 30_000:
                failures.append(f'Cue age changed at {seq}')
            if (wire.get('nativeGuidanceVisible') is False or wire.get('metersToCurrent', -1) < 0
                    or any(wire.get(key) for key in ('newRouteRequested', 'locationPending', 'completed', 'destinationReached'))):
                failures.append(f'Ineligible current cue at {seq}')
        if consumer['current'] is None and consumer['following'] is not None:
            failures.append(f'Orphan following cue at {seq}')
    final = reports[-1] if reports else None
    if final is not None and not final.get('success'):
        failures.append('Instrumentation failed; inspect its assertions')
    if mismatched and not matched:
        failures.append('No sequence-matched consumer samples; cannot verify source/consumer agreement')
    wires = [sample['wire'] for sample in samples]
    return {'transcript': str(path), 'complete': final is not None,
            'instrumentation_success': None if final is None else final['success'],
            'evidence': 'sampled native Maps callbacks and consumer state; no Bluetooth hardware',
            'samples': len(samples), 'sampled_duration_ms': samples[-1]['sampleElapsedMillis'] - samples[0]['sampleElapsedMillis'],
            'unique_native_steps': len(steps), 'consumer_states': dict(states), 'pair_transitions': pairs,
            'consumer_sequence_matched': matched, 'consumer_sequence_mismatched': mismatched,
            'attached_consumer_samples': attached_samples, 'guiding_consumer_samples': guiding_samples,
            'max_capture_errors': max(w.get('errors', 0) for w in wires),
            'max_dropped_publications': max(w.get('dropped', 0) for w in wires),
            'raw_rerouting_samples': sum(bool(w.get('rerouting')) for w in wires),
            'visible_background_rerouting_samples': sum(bool(w.get('rerouting')) and w.get('nativeGuidanceVisible') is True for w in wires),
            'negative_distance_samples': sum(w.get('metersToCurrent', 0) < 0 for w in wires),
            'invariant_failures': failures}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('transcript', type=Path)
    parser.add_argument('--output', type=Path)
    args = parser.parse_args()
    result = summarize(args.transcript)
    rendered = json.dumps(result, indent=2) + '\n'
    if args.output:
        if args.output.resolve() == args.transcript.resolve():
            parser.error('Output must not overwrite transcript')
        args.output.write_text(rendered, encoding='utf-8')
    print(rendered, end='')
    raise SystemExit(1 if result['invariant_failures'] or not result['complete'] else 0)
