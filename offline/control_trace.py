"""Compare private control observations without exporting raw payloads or timing."""
from collections import Counter, defaultdict
import hashlib


def _signature(record):
    payload = record.get('hex')
    digest = hashlib.sha256(bytes.fromhex(payload)).hexdigest() if payload is not None else ''
    return tuple(record[key] for key in ('type', 'request', 'value', 'index', 'length', 'result')) + (
        record['site'], digest,
    )


def _summarize(capture):
    if capture['mode'] != 'control' or capture['pending']:
        raise ValueError('expected a completed control capture')
    controls, paths = [], defaultdict(list)
    bulk_failed = bulk_short = bulk_bytes = 0
    for record in capture['records']:
        if record['kind'] == 'bulk':
            if 'hex' in record or record.get('payload_requested'):
                raise ValueError('unexpected bulk payload')
            result = record['result']
            bulk_failed += result < 0
            bulk_short += 0 <= result < record['length']
            bulk_bytes += max(result, 0)
            continue
        if record['kind'] != 'control':
            raise ValueError('unknown transfer kind')
        signature = _signature(record)
        controls.append(signature)
        paths[record['site']].append(signature)
    return controls, dict(paths), {
        'failed_bulk_calls': bulk_failed, 'short_bulk_calls': bulk_short,
        'successful_bulk_bytes': bulk_bytes,
        'failed_control_calls': sum(row[5] < 0 for row in controls),
    }


def compare_control_captures(first, second):
    """Report evidence equality; does not declare a valid hardware startup protocol."""
    first_rows, first_paths, first_stats = _summarize(first)
    second_rows, second_paths, second_stats = _summarize(second)
    return {
        'same_control_multiset': Counter(first_rows) == Counter(second_rows),
        'same_global_control_order': first_rows == second_rows,
        'same_per_site_control_order': first_paths == second_paths,
        'first_control_count': len(first_rows),
        'second_control_count': len(second_rows),
        'first': first_stats, 'second': second_stats,
    }
