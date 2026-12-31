#!/usr/bin/env python3
"""Offline checks for the public repository. Run from any directory."""
from hashlib import sha256
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import unquote, urlsplit
from xml.etree import ElementTree
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / 'android-app' / 'UnoOneAgent'
errors = []
links = 0


def check(condition, message):
    if not condition:
        errors.append(message)


class Embedded(HTMLParser):
    def __init__(self):
        super().__init__()
        self.refs = []

    def handle_starttag(self, tag, attrs):
        self.refs.extend(v for k, v in attrs if k in ('src', 'href', 'poster') and v)


def inspect_document(path):
    global links
    content = path.read_text(encoding='utf-8-sig')
    html = Embedded()
    html.feed(content)
    for url in re.findall(r'\]\(([^\s)]+)\)', content) + html.refs:
        part = urlsplit(url)
        if part.scheme in ('https', 'http', 'mailto') or part.netloc:
            continue
        target = (path.parent / unquote(part.path)).resolve() if part.path else path
        valid = target.is_relative_to(ROOT) and target.exists()
        check(valid, f'{path.relative_to(ROOT)} missing local reference {url}')
        if valid and part.fragment and target.suffix == '.md':
            titles = re.findall(r'^#+\s+(.+)$', target.read_text(encoding='utf-8'), re.M)
            anchors = [re.sub(r'[^\w -]', '', t.lower()).strip().replace(' ', '-') for t in titles]
            check(unquote(part.fragment) in anchors, f'Unknown heading {url}')
        links += 1


def main():
    wrapper = APP / 'gradle/wrapper'
    check(sha256((wrapper / 'gradle-wrapper.jar').read_bytes()).hexdigest() ==
          '2db75c40782f5e8ba1fc278a5574bab070adccb2d21ca5a6e5ed840888448046',
          'Unexpected Gradle wrapper. Verify against gradle.org/release-checksums.')
    props = (wrapper / 'gradle-wrapper.properties').read_text().splitlines()
    check('distributionSha256Sum=f397b287023acdba1e9f6fc5ea72d22dd63669d59ed4a289a29b1a76eee151c6'
          in props, 'Expected pinned Gradle 8.11.1 binary distribution')
    for name in ['README.md', 'LICENSE', 'NOTICE.md', 'CONTRIBUTING.md', 'SECURITY.md',
                 'ROADMAP.md', 'SUPPORT.md', 'CODE_OF_CONDUCT.md',
                 '.github/ISSUE_TEMPLATE/bug.yml', '.github/ISSUE_TEMPLATE/feature.yml',
                 'packages/android-vault-jni/src/lib.rs', 'Cargo.lock']:
        check((ROOT / name).is_file(), f'Missing {name}')
    for name in ('unoone-mobile.svg', 'social.svg', 'header.svg', 'license.svg', 'download-android.svg'):
        ElementTree.parse(ROOT / 'brand' / name)
    for name in ('smartdeploy.svg', 'conversation.svg', 'reminder-route.svg'):
        svg = ElementTree.parse(ROOT / 'brand' / name)
        check(all(el.tag.split('}')[-1] not in ('script', 'foreignObject', 'image') and
                  all(not k.lower().startswith('on') and (not k.endswith('href') or v.startswith('#'))
                      for k, v in el.attrib.items()) for el in svg.iter()),
              f'{name} must remain a self-contained illustration')
        css = svg.findtext('{http://www.w3.org/2000/svg}style', '')
        check('prefers-reduced-motion' in css and 'animation:none' in css and '@keyframes' in css,
              f'{name} must provide a reduced motion view')
    # Check the artwork Android actually selects, including round and system-tinted icons.
    res = APP / 'app/src/main/res'
    android = '{http://schemas.android.com/apk/res/android}'
    application = ElementTree.parse(res.parent / 'AndroidManifest.xml').find('application')
    for attribute, name in (('icon', 'ic_launcher'), ('roundIcon', 'ic_launcher_round')):
        check(application.get(android + attribute) == '@mipmap/' + name, 'Unexpected ' + attribute)
        layers = ElementTree.parse(res / 'mipmap' / (name + '.xml')).getroot()
        expected = {'foreground': 'ic_launcher_foreground', 'background': 'ic_launcher_background',
                    'monochrome': 'ic_unoone_mask'}
        for kind, icon in expected.items():
            layer = layers.find(kind)
            check(layer is not None and layer.get(android + 'drawable') == '@drawable/' + icon,
                  f'Unexpected {kind} in {name}')
            ElementTree.parse(res / 'drawable' / (icon + '.xml'))
    eye = ElementTree.parse(res / 'drawable/ic_launcher_foreground.xml')
    colors = [path.get(android + 'fillColor') for path in eye.findall('path')]
    check(colors == ['#F9FAFF', '#8B5CF6', '#EAE3FF'], 'Missing official purple eye layers')
    mask = ElementTree.parse(res / 'drawable/ic_unoone_mask.xml').find('path')
    check(mask.get(android + 'fillType') == 'evenOdd' and mask.get(android + 'pathData', '').count('M') >= 3,
          'Themed icons must retain a visible pupil and highlight')
    splash = ElementTree.parse(res / 'values-v31/themes.xml')
    check(splash.findtext(".//item[@name='android:windowSplashScreenAnimatedIcon']") == '@mipmap/ic_launcher',
          'Android splash must use the same launcher artwork')
    license_name = (ROOT / 'LICENSE').read_text(encoding='utf-8').splitlines()[0]
    readme = (ROOT / 'README.md').read_text(encoding='utf-8')
    check(f'[{license_name}](LICENSE)' in readme, 'README must link the named license')
    check(f'[![{license_name}](brand/license.svg)](LICENSE)' in readme,
          'README license badge must point to the license')
    for path in [*ROOT.glob('*.md'), *ROOT.glob('brand/*.md'), *APP.glob('*.md'), *APP.glob('docs/*.md'),
                 APP / 'docs/watch.html', ROOT / '.github/pull_request_template.md']:
        inspect_document(path)
    # GitHub renders a repository file view for MP4 and HTML links. Each preview
    # should open its matching browser player, with an offline copy in the source tree.
    offline = (APP / 'docs/watch.html').read_text(encoding='utf-8')
    for doc in (ROOT / 'README.md', APP / 'README.md', APP / 'docs/GUIDES.md'):
        body = doc.read_text(encoding='utf-8')
        for clip in ('tour', 'reminders', 'device'):
            url = f'https://www.inbharat.ai/unoone/mobile#watch-{clip}'
            expected = 1 if doc.name == 'GUIDES.md' else 2
            check(body.count(f'({url})') == expected, f'Check {doc.name} walkthrough for {clip}')
            check(f'id="watch-{clip}"' in offline and f'src="media/{clip}.mp4"' in offline,
                  f'Missing offline player for {clip}')
            check((APP / f'docs/media/{clip}.mp4').stat().st_size > 100000,
                  f'Check video asset for {clip}')
        check('.mp4)' not in body and 'watch.html)' not in body, f'Use player links in {doc.name}')
    # Exercise the signed APK checker without an SDK, a signing key or a device.
    import runpy
    verifier = runpy.run_path(str(APP / 'scripts/verify_beta.py'))
    check_code = verifier['check_code']
    features = verifier['PUBLIC_FEATURES']
    check(set(features) == {'SmartDeploy', 'voice', 'mail', 'self-chat', 'due reminders'},
          'Missing a required public APK feature group')
    chunks = [term.encode('ascii') for terms in features.values() for term in terms]
    check_code(iter(chunks), public=True)
    for i, term in enumerate(chunks):
        try:
            check_code(chunks[:i] + chunks[i+1:], public=True)
        except ValueError:
            continue
        check(False, f'APK checker accepted a missing feature marker: {term!r}')
    for public in (False, True):
        try:
            check_code(chunks + [b'DebugCommandReceiver'], public=public)
        except ValueError:
            continue
        check(False, 'APK checker accepted debug controls')
    import subprocess
    subprocess.run([sys.executable, str(APP / 'app/distribution/verify_source_boundaries.py')], check=True)
    if (ROOT / '.git').exists():
        from subprocess import check_output
        tracked = check_output(['git', 'ls-files', '-z'], cwd=ROOT).decode().split('\0')
        for name in filter(None, tracked):
            check(not re.search(r'(?i)(?:^|/)(?:build|\.codex|\.gradle|\.idea|vault-core)/'
                                r'|(?:^|/)(?:local|signing)\.properties$|(?:^|/)\.env(?:\.|$)'
                                r'|espeak-ng-data\.zip$|\.(?:apk|aab|apks|so|pem|p12|jks|keystore|'
                                r'key|q8|gguf|safetensors|db|log|sqlite|hprof)$', name),
                  f'Private or generated file in index {name}')
    if errors:
        print('\n'.join(errors), file=sys.stderr)
        return 1
    print(f'Passed public tree checks and {links} local document references')
    return 0


if __name__ == '__main__':
    sys.exit(main())
