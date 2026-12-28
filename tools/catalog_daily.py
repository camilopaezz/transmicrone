#!/usr/bin/env python3
"""Build, assess, archive, and publish a daily catalog independently of the app."""
from __future__ import annotations

import argparse
import copy
import gzip
import hashlib
import json
import os
import sys
import tarfile
import traceback
import urllib.request
from datetime import datetime, timezone
from pathlib import Path
from unittest.mock import patch
from zoneinfo import ZoneInfo

import build_catalog
from pack_android_catalog import pack
from probe_catalog_sources import ResponseCapture
from catalog_health import publication_health

SECTIONS = {
    "places": "place_id", "servicios": "route_id", "service_hours": "catalog_id",
    "service_routes": "catalog_id", "serving": None,
}
# Android rejects artifacts above these limits; see PublishedCatalogRepository.kt.
ANDROID_MAX_DOWNLOAD_BYTES = 5 * 1024 * 1024
ANDROID_MAX_CATALOG_BYTES = 32 * 1024 * 1024
# Warn early enough to ship an app with higher limits before publication stops.
ANDROID_SIZE_WARNING_RATIO = 0.75


def encode(value: object) -> bytes:
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode()


def sha(raw: bytes) -> str:
    return hashlib.sha256(raw).hexdigest()


def verify_public(obj: dict) -> None:
    import urllib.request
    request = urllib.request.Request(obj['url'], headers={'User-Agent': 'transminuto-catalog/1.0'})
    with urllib.request.urlopen(request, timeout=60) as response:
        if sha(response.read()) != obj['sha256']:
            raise RuntimeError('Public catalog download checksum mismatch')


def annotation_text(value: object) -> str:
    """Escape a value for a GitHub Actions workflow command message."""
    return str(value).replace('%', '%25').replace('\r', '%0D').replace('\n', '%0A')


def failure_annotations(report: dict, limit: int = 10) -> list[str]:
    """Error annotations naming why a run failed.

    The run page and the failure email show annotations without signing in,
    so a rejected day names its reason instead of only an exit code.
    """
    reasons = [f'Validation: {error}' for error in report.get('errors') or []]
    for key, label in (('build_error', 'Builder'), ('error', 'Run'), ('publication_error', 'Publication')):
        if report.get(key):
            reasons.append(f'{label}: {report[key]}')
    if not reasons:
        reasons.append(f"Publication {report.get('publication', 'failed')} with no recorded reason; see the report")
    shown = reasons[:limit]
    if len(reasons) > limit:
        shown.append(f'{len(reasons) - limit} more reasons in the report')
    return [f'::error title=Catalog rejected::{annotation_text(reason)}' for reason in shown]


def gtfs_bodies(directory: Path) -> list[dict]:
    """Captured GTFS archives: about 160 MB each, already compressed."""
    found = []
    for path in sorted(directory.glob('response-*.json')):
        metadata = json.loads(path.read_text())
        if metadata.get('body') and metadata['url'].split('?')[0].endswith('.zip'):
            found.append({key: metadata.get(key) for key in ('body', 'url', 'bytes', 'sha256')})
    return found


def archive_responses(directory: Path, destination: Path, omit: frozenset[str] = frozenset()) -> None:
    """Only expose the final filename after the archive is fully closed.

    Bodies named in omit are left out; their metadata files stay.
    """
    destination.unlink(missing_ok=True)
    temporary = destination.with_suffix(destination.suffix + '.partial')
    skip = lambda info: None if Path(info.name).name in omit else info
    try:
        with tarfile.open(temporary, 'w:gz') as archive:
            archive.add(directory, arcname='responses', filter=skip)
        temporary.replace(destination)
    finally:
        temporary.unlink(missing_ok=True)


def clean(value):
    if isinstance(value, dict):
        return {key: clean(item) for key, item in value.items()
                if key not in {"generated_at", "fetched_at", "retrieved_at"}}
    if isinstance(value, list):
        return [clean(item) for item in value]
    return value


def records(catalog: dict, section: str) -> dict:
    key = SECTIONS[section]
    def canonical(row):
        value = clean(row)
        fields = {'places': ('platforms', 'served_route_ids', 'served_painted'),
                  'servicios': ('catalog_ids_sharing_painted',),
                  'service_hours': ('windows',)}
        for field in fields.get(section, ()):
            if field in value:
                value[field] = sorted(value[field], key=encode)
        return value
    return {str(row[key]) if key else f"{row['place_id']}:{row['route_id']}": canonical(row)
            for row in catalog.get(section, [])}


def compare(before: dict, after: dict) -> dict:
    result = {}
    for section in SECTIONS:
        old, new = records(before, section), records(after, section)
        changed = sorted(key for key in old.keys() & new.keys() if old[key] != new[key])
        result[section] = {
            "added": sorted(new.keys() - old.keys()), "removed": sorted(old.keys() - new.keys()),
            "changed": changed,
            "examples": [{"id": key, "before": old[key], "after": new[key]} for key in changed[:3]],
        }
    return result


def prior_removal_evidence(observation: dict | None) -> dict:
    """Carry evidence through failed runs and migrate the old one-day report."""
    if not observation:
        return {}
    if 'removal_evidence' in observation:
        return copy.deepcopy(observation['removal_evidence'])
    if not observation.get('valid'):
        return {}
    day = datetime.fromisoformat(observation['started_at']).astimezone(ZoneInfo('America/Bogota')).date().isoformat()
    return {section: {identity: {'first_seen': day, 'last_seen': day, 'observations': 1}
                      for identity in change.get('removed', [])}
            for section, change in observation.get('changes', {}).items()}


def android_size_check(compressed: int, decompressed: int) -> tuple[list[str], list[str]]:
    errors, warnings = [], []
    for label, size, limit in (('compressed', compressed, ANDROID_MAX_DOWNLOAD_BYTES),
                               ('decompressed', decompressed, ANDROID_MAX_CATALOG_BYTES)):
        if size > limit:
            errors.append(f'Android catalog {label} size {size} exceeds the app limit {limit}')
        elif size > limit * ANDROID_SIZE_WARNING_RATIO:
            warnings.append(f'Android catalog {label} size {size} is above {ANDROID_SIZE_WARNING_RATIO:.0%} of the app limit {limit}')
    return errors, warnings


def assess(catalog: dict, baseline: dict, build_exit: int, now: datetime, prior_observation: dict | None = None) -> dict:
    errors = []
    if build_exit:
        errors.append(f"Builder exited {build_exit}")
    if catalog.get("schema_version") != 1:
        errors.append("Unsupported source catalog schema")
    if catalog.get("failures"):
        errors.append(f"{len(catalog['failures'])} source or join failures")
    sources = {source['kind']: source for source in catalog.get('sources', [])}
    for kind in ('gtfs', 'gis-estaciones', 'gis-paraderos', 'gis-servicios', 'catalog-searchRutaByTipo', 'catalog-infoRuta'):
        if kind not in sources:
            errors.append(f"Missing source: {kind}")
    for section, key in SECTIONS.items():
        rows = catalog.get(section, [])
        if not rows:
            errors.append(f"Empty {section}")
        if len(records(catalog, section)) != len(rows):
            errors.append(f"Duplicate identities in {section}")
    places = records(catalog, 'places')
    routes = records(catalog, 'servicios')
    if any(edge['place_id'] not in places or str(edge['route_id']) not in routes for edge in catalog.get('serving', [])):
        errors.append('Serving edge references an unknown place or route')
    expected = sources.get('catalog-searchRutaByTipo', {}).get('count', 0)
    detail_source = sources.get('catalog-infoRuta', {})
    if not expected or detail_source.get('ok') != expected or detail_source.get('candidates') != expected or detail_source.get('fail'):
        errors.append('Not every catalog variant has a fresh successful route-detail fetch')
    for section in ('service_routes', 'service_hours'):
        if len(catalog.get(section, [])) != expected:
            errors.append(f'Incomplete {section}: expected {expected}')
    for row in catalog.get('service_routes', []):
        if not row.get('stops') or row.get('fetched_at') != catalog.get('generated_at'):
            errors.append(f"Missing or stale route detail: {row.get('catalog_id')}")
    gtfs = sources.get('gtfs', {})
    try:
        modified = datetime.strptime(gtfs['name'][5:13], '%Y%m%d').replace(tzinfo=timezone.utc)
        if not 0 <= (now.date() - modified.date()).days <= 2:
            errors.append('GTFS snapshot is older than two days or future-dated')
        info = gtfs['feed_info'][0]
        today = now.strftime('%Y%m%d')
        if not info['feed_start_date'] <= today <= info['feed_end_date']:
            errors.append('GTFS validity does not cover today')
    except (KeyError, IndexError, ValueError):
        errors.append('Missing or invalid GTFS dates')
    changes = compare(baseline, catalog)
    for section, change in changes.items():
        old_count = len(baseline.get(section, []))
        if old_count and len(change['removed']) * 10 > old_count:
            errors.append(f'{section}: more than 10% of records disappeared')
    evidence = prior_removal_evidence(prior_observation)
    if not errors:
        # A valid reappearance clears evidence. Invalid collections neither count
        # missing records nor clear previously observed absences.
        today = now.astimezone(ZoneInfo('America/Bogota')).date().isoformat()
        updated = {}
        for section, change in changes.items():
            updated[section] = {}
            for identity in change['removed']:
                previous = evidence.get(section, {}).get(identity)
                if previous and previous['last_seen'] <= today:
                    entry = dict(previous)
                    if previous['last_seen'] < today:
                        entry.update(last_seen=today, observations=previous['observations'] + 1)
                else:
                    entry = {'first_seen': today, 'last_seen': today, 'observations': 1}
                updated[section][identity] = entry
        evidence = updated
    pending = {section: [identity for identity in change['removed']
                         if evidence.get(section, {}).get(identity, {}).get('observations', 0) < 2]
               for section, change in changes.items()}
    return {'valid': not errors, 'promotable': not errors,
            'errors': errors, 'holds': [], 'pending_removals': pending,
            'changes': changes, 'removal_evidence': evidence}


def publication_catalog(candidate: dict, baseline: dict, pending: dict) -> tuple[dict, dict]:
    """Retain uncertain removals and their dependencies without replacing fresh rows.

    Assessment and removal evidence always use the unmodified source observation.
    The returned catalog alone is packed, hashed, and used as the next baseline.
    """
    merged = copy.deepcopy(candidate)
    # Preserve fetched_at and all other provenance on retained rows.
    def indexed(catalog, section):
        key = SECTIONS[section]
        return {str(row[key]) if key else f"{row['place_id']}:{row['route_id']}": copy.deepcopy(row)
                for row in catalog.get(section, [])}
    rows = {section: indexed(candidate, section) for section in SECTIONS}
    old = {section: indexed(baseline, section) for section in SECTIONS}
    retained = {section: {} for section in SECTIONS}

    def retain(section, identity, reason):
        if identity not in rows[section]:
            if identity not in old[section]:
                raise ValueError(f'Missing publication dependency: {section}/{identity}')
            rows[section][identity] = old[section][identity]
            retained[section][identity] = reason

    for section, identities in pending.items():
        for identity in identities:
            retain(section, identity, 'pending_removal')
    for edge in rows['serving'].values():
        retain('places', edge['place_id'], 'serving_dependency')
        retain('servicios', str(edge['route_id']), 'serving_dependency')
    for service in rows['servicios'].values():
        ids = set(map(str, service.get('catalog_ids_sharing_painted', [])))
        if service.get('catalog_id') is not None:
            ids.add(str(service['catalog_id']))
        for identity in ids:
            for section in ('service_hours', 'service_routes'):
                # These catalog IDs are optional metadata; older baselines can
                # reference an ID that neither source ever supplied.
                if identity in old[section]:
                    retain(section, identity, 'service_dependency')

    edges_by_place = {identity: [] for identity in rows['places']}
    for edge in rows['serving'].values():
        service = rows['servicios'][str(edge['route_id'])]
        edge['painted'] = service.get('painted')
        edges_by_place[edge['place_id']].append(edge['route_id'])
    for identity, place in rows['places'].items():
        ids = sorted(edges_by_place[identity], key=str)
        place['served_route_ids'] = [str(rid) for rid in ids]
        place['served_painted'] = sorted({rows['servicios'][str(rid)]['painted'] for rid in ids
                                         if rows['servicios'][str(rid)].get('painted')})
    for section in SECTIONS:
        merged[section] = [rows[section][key] for key in sorted(rows[section])]
    merged['counts'] = {**candidate.get('counts', {}),
                        'places': len(merged['places']), 'servicios': len(merged['servicios']),
                        'serving_edges': len(merged['serving']),
                        'estaciones': sum(p.get('kind') == 'estacion' for p in merged['places']),
                        'paraderos': sum(p.get('kind') == 'paradero' for p in merged['places']),
                        'estaciones_with_tm': sum(p.get('kind') == 'estacion' and bool(p.get('tm_code'))
                                                  for p in merged['places'])}
    merged['retained_records'] = retained
    return merged, retained


class PublicBaseline:
    """Read the published baseline for PR previews without storage credentials."""
    def read(self, name):
        request = urllib.request.Request(
            'https://transminuto-catalog.cpzhmlb.uk/catalog/' + name,
            headers={'User-Agent': 'transminuto-catalog/1.0'})
        with urllib.request.urlopen(request, timeout=60) as response:
            return response.read()


class R2:
    def __init__(self):
        import boto3
        from botocore.config import Config
        self.bucket = os.environ['R2_BUCKET']
        self.prefix = os.environ.get('R2_PREFIX', 'catalog').strip('/')
        self.public = os.environ['R2_PUBLIC_URL'].rstrip('/')
        if not self.public.startswith('https://'):
            raise ValueError('R2_PUBLIC_URL must use HTTPS')
        self.client = boto3.client('s3', region_name='auto',
            endpoint_url=f"https://{os.environ['R2_ACCOUNT_ID']}.r2.cloudflarestorage.com",
            aws_access_key_id=os.environ['R2_ACCESS_KEY_ID'],
            aws_secret_access_key=os.environ['R2_SECRET_ACCESS_KEY'],
            config=Config(retries={'max_attempts': 3, 'mode': 'standard'},
                          request_checksum_calculation='when_required', response_checksum_validation='when_required'))

    def key(self, name):
        return f'{self.prefix}/{name}'

    def read(self, name):
        from botocore.exceptions import ClientError
        try:
            response = self.client.get_object(Bucket=self.bucket, Key=self.key(name))
            with response['Body'] as body:
                return body.read()
        except ClientError as error:
            if error.response['Error']['Code'] in ('NoSuchKey', '404'):
                return None
            raise

    def put(self, name, raw, content_type='application/json', mutable=False):
        args = dict(Bucket=self.bucket, Key=self.key(name), Body=raw, ContentType=content_type,
                    CacheControl='no-cache' if mutable else 'public, max-age=31536000, immutable',
                    Metadata={'sha256': sha(raw)})
        if not mutable:
            args['IfNoneMatch'] = '*'
        self.client.put_object(**args)
        if self.read(name) != raw:
            raise RuntimeError(f'R2 read-back mismatch: {name}')
        return {'key': name, 'url': f'{self.public}/{self.key(name)}', 'sha256': sha(raw), 'bytes': len(raw)}

    def archive(self, name, path):
        self.client.upload_file(str(path), self.bucket, self.key(name),
            ExtraArgs={'ContentType': 'application/gzip', 'Metadata': {'sha256': sha(path.read_bytes())}})
        result = self.client.head_object(Bucket=self.bucket, Key=self.key(name))
        if result['ContentLength'] != path.stat().st_size:
            raise RuntimeError('R2 evidence archive length mismatch')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--out', type=Path, required=True)
    parser.add_argument('--build-only', action='store_true', help='Exercise collection without configured R2')
    parser.add_argument('--preview', action='store_true',
                        help='Assess selective publication against public baseline without R2 writes')
    args = parser.parse_args()
    if args.preview and args.build_only:
        parser.error('--preview and --build-only are mutually exclusive')
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=True)
    now = datetime.now(timezone.utc)
    version = now.strftime('%Y%m%dT%H%M%SZ') + '-' + os.environ.get('GITHUB_RUN_ID', 'local') + '-' + os.environ.get('GITHUB_RUN_ATTEMPT', '1')
    store, previous_manifest, prior_observation, baseline = None, None, None, {}
    published_manifest = None
    observation_loaded = False
    report = {'version': version, 'started_at': now.isoformat(), 'mode': 'preview' if args.preview else ('build-only' if args.build_only else 'r2'),
              'run_url': f"https://github.com/{os.environ.get('GITHUB_REPOSITORY', 'camilopaezz/transmicrone')}/actions/runs/{os.environ.get('GITHUB_RUN_ID', '')}"}
    code = 1
    try:
        if not args.build_only:
            reader = PublicBaseline() if args.preview else R2()
            if not args.preview:
                store = reader
            previous = reader.read('current.json')
            previous_manifest = json.loads(previous) if previous else None
            published_manifest = previous_manifest
            observation = reader.read('latest-observation.json')
            prior_observation = json.loads(observation) if observation else None
            # Preserve the ledger even if collection aborts before assessment.
            report['removal_evidence'] = prior_removal_evidence(prior_observation)
            observation_loaded = True
            if previous_manifest:
                raw = reader.read(previous_manifest['source_catalog']['key'])
                if raw is None or sha(raw) != previous_manifest['source_catalog']['sha256']:
                    raise RuntimeError('Previous R2 catalog missing or checksum mismatch')
                baseline = json.loads(gzip.decompress(raw))
        if not baseline:
            baseline = json.loads((build_catalog.DATA / 'catalog.json').read_text())
            report['baseline'] = 'bundled catalog; first R2 publication'
        else:
            report['baseline'] = previous_manifest['version']
        capture = ResponseCapture(out / 'responses', retries=2)
        identity_baseline = out / 'identity-baseline.json'
        identity_baseline.write_bytes(encode(baseline))
        argv = ['build_catalog.py', '--out', str(out / 'catalog.json'), '--test-out', str(out / 'test-case.json'),
                '--work-dir', str(out / 'gtfs'), '--sleep', '0.2', '--identity-baseline', str(identity_baseline)]
        try:
            with patch.object(sys, 'argv', argv), patch.object(build_catalog, 'http_json', capture.http_json), patch.object(build_catalog, 'http_bytes', capture.http_bytes):
                build_exit = build_catalog.main()
        except (Exception, SystemExit) as error:
            report['build_error'] = str(error)
            build_exit = 1
        if not (out / 'catalog.json').exists():
            raise RuntimeError('Builder did not produce a candidate catalog')
        candidate = json.loads((out / 'catalog.json').read_text())
        assessment = assess(candidate, baseline if previous_manifest else {}, build_exit, now, prior_observation)
        # The bundled catalog is useful for first-run comparison, but is not a prior publication.
        assessment['changes'] = compare(baseline, candidate)
        report.update(assessment)
        report['observed_counts'] = candidate['counts']
        publication = candidate
        if assessment['valid']:
            publication, report['retained_records'] = publication_catalog(
                candidate, baseline if previous_manifest else {}, assessment['pending_removals'])
        report['counts'] = publication['counts']
        report['published_changes'] = compare(baseline, publication)
        (out / 'publication-catalog.json').write_bytes(encode(publication))
        report['source_failures'] = candidate['failures']
        report['source_warnings'] = candidate.get('warnings', [])
        payload = {section: records(publication, section) for section in SECTIONS}
        report['content_sha256'] = sha(encode(payload))
        packed_raw = encode(pack(publication))
        packed = gzip.compress(packed_raw, mtime=0)
        # Every installed app would reject an oversized artifact, so it cannot be published.
        size_errors, size_warnings = android_size_check(len(packed), len(packed_raw))
        if size_errors:
            assessment['errors'] = assessment['errors'] + size_errors
            assessment['valid'] = assessment['promotable'] = False
        assessment['size_warnings'] = size_warnings
        for warning in size_warnings:
            print(f'::warning title=Catalog size::{warning}', flush=True)
        report.update({key: assessment[key] for key in ('errors', 'valid', 'promotable', 'size_warnings')})
        (out / 'catalog.json.gz').write_bytes(packed)
        source = gzip.compress(encode(publication), mtime=0)
        (out / 'source-catalog.json.gz').write_bytes(source)
        (out / 'changes.json').write_bytes(encode(assessment['changes']))
        baseline_payload = {section: records(baseline, section) for section in SECTIONS}
        unchanged = previous_manifest and sha(encode(baseline_payload)) == report['content_sha256']
        if args.preview:
            report['preview_result'] = 'invalid' if not assessment['valid'] else ('unchanged' if unchanged else 'publish')
        if store:
            base = f'versions/{version}'
            source_object = store.put(f'{base}/source-catalog.json.gz', source, 'application/gzip')
            artifact = store.put(f'{base}/catalog.json.gz', packed, 'application/gzip')
            manifest = {'schema_version': 1, 'catalog_schema_version': 1, 'version': version,
                        'generated_at': candidate['generated_at'], 'content_sha256': report['content_sha256'],
                        'checked_at': now.isoformat(),
                        'catalog': artifact, 'source_catalog': source_object, 'run_url': report['run_url']}
            report['candidate_manifest'] = store.put(f'{base}/manifest.json', encode(manifest))
            # Public read-back exercises the same path a future app will use.
            for obj in (artifact, report['candidate_manifest']):
                verify_public(obj)
            report['publication'] = 'invalid' if not assessment['valid'] else ('unchanged' if unchanged else 'pending')
            # Archive evidence before promoting the pointer.
            report['manifest'] = manifest
        else:
            report['publication'] = ('preview' if assessment['valid'] else 'invalid') if args.preview else 'build-only'
        # Invalid source observations never advance the published pointer.
        code = 0 if assessment['valid'] else 1
    except Exception as error:
        report['error'] = str(error)
        traceback.print_exc()
    finally:
        try:
            if (out / 'responses').exists():
                archive_responses(out / 'responses', out / 'responses.tar.gz')
            if store:
                if (out / 'responses.tar.gz').exists():
                    # R2 keeps evidence indefinitely, so it gets everything except
                    # the GTFS archive. The Actions artifact keeps the full set.
                    omitted = gtfs_bodies(out / 'responses')
                    report['r2_omitted_bodies'] = omitted
                    archive_responses(out / 'responses', out / 'r2-responses.tar.gz',
                                      frozenset(item['body'] for item in omitted))
                    store.archive(f'observations/{version}/responses.tar.gz', out / 'r2-responses.tar.gz')
                promote = code == 0 and report.get('promotable', False)
                if promote and report.get('publication') != 'unchanged':
                    report['publication'] = 'ready'
                report['publication_health'] = publication_health(published_manifest, datetime.now(timezone.utc))
                # Persist the assessment and change evidence before changing the published pointer.
                store.put(f'observations/{version}/report.json', encode(report))
                if observation_loaded:
                    store.put('latest-observation.json', encode(report), mutable=True)
                if promote and report.get('publication') != 'unchanged':
                    current = store.put('current.json', encode(report['manifest']), mutable=True)
                    report['publication'] = 'published'
                    verify_public(current)
                    published_manifest = report['manifest']
                elif promote:
                    # The retained manifest points at the previous object, not
                    # the newly built candidate that was verified above.
                    verify_public(previous_manifest['catalog'])
                    refreshed = {**previous_manifest, 'checked_at': now.isoformat(), 'last_checked_run_url': report['run_url']}
                    current = store.put('current.json', encode(refreshed), mutable=True)
                    verify_public(current)
                    published_manifest = refreshed
                report['publication_health'] = publication_health(published_manifest, datetime.now(timezone.utc))
                store.put(f'observations/{version}/publication.json', encode({
                    'publication': report.get('publication', 'failed'),
                    'finished_at': datetime.now(timezone.utc).isoformat(),
                    'publication_health': report['publication_health'],
                }))
                if observation_loaded:
                    store.put('latest-observation.json', encode(report), mutable=True)
        except Exception as error:
            report['publication_error'] = str(error)
            code = 1
            traceback.print_exc()
        report['finished_at'] = datetime.now(timezone.utc).isoformat()
        if store:
            report['publication_health'] = publication_health(published_manifest, datetime.now(timezone.utc))
            if report['publication_health']['status'] != 'fresh':
                print('::warning title=Catalog freshness::Published catalog has not been successfully verified within 48 hours, or its manifest is unavailable. See the report.', flush=True)
        (out / 'report.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n')
        summary = f"Catalog {version}: {report.get('publication', 'failed')}\n\n" + json.dumps({key: report.get(key) for key in ('preview_result', 'counts', 'errors', 'pending_removals', 'retained_records', 'size_warnings', 'publication_health', 'source_warnings', 'error', 'publication_error')}, ensure_ascii=False, indent=2)
        print(summary, flush=True)
        if code != 0:
            for line in failure_annotations(report):
                print(line, flush=True)
        if code == 0 and any(report.get('retained_records', {}).values()):
            print('::notice title=Catalog removals deferred::Validated catalog prepared; uncertain removals and required dependencies retained. See the report.', flush=True)
        if os.environ.get('GITHUB_STEP_SUMMARY'):
            with open(os.environ['GITHUB_STEP_SUMMARY'], 'a') as stream:
                stream.write('## Daily catalog\n\n```\n' + summary + '\n```\n')
    return code


if __name__ == '__main__':
    raise SystemExit(main())
