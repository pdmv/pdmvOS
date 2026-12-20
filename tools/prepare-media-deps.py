#!/usr/bin/env python3
"""Verify the pinned Maven cache and expose AAR classes/resources to the offline SDK build."""
import hashlib,json,pathlib,re,shutil,xml.etree.ElementTree as ET,zipfile
root=pathlib.Path(__file__).resolve().parents[1]
cache=root/'.local/media3';lock=json.loads((root/'gradle/media3-artifacts.lock.json').read_text());out=cache/'unpacked'
sdk_api=int(dict(line.split('=',1)for line in (root/'gradle/android-toolchain.properties').read_text().splitlines()if '='in line)['compileSdk'])
version=dict(line.split('=',1)for line in (root/'gradle/media3.properties').read_text().splitlines()if '='in line)['version']
if {item['coordinate'].rsplit(':',1)[1]for item in lock if item['coordinate'].startswith('androidx.media3:')}!={version}:raise SystemExit('Media3 version and artifact lock differ')
manifest=ET.parse(root/'app/src/main/AndroidManifest.xml').getroot();android='{http://schemas.android.com/apk/res/android}'
permissions={item.get(android+'name')for item in manifest.findall('uses-permission')}
jars=[];resources=[];packages=[];assets=[];dexers=[]
for artifact in lock:
    source=cache/'artifacts'/artifact['file']
    if not source.is_file():raise SystemExit('Media dependency cache missing; run tools/fetch-media-deps.sh online first: '+source.name)
    if hashlib.sha256(source.read_bytes()).hexdigest()!=artifact['sha256']:raise SystemExit('Media dependency checksum mismatch: '+source.name)
    if artifact['type']=='tool':dexers.append(str(source));continue
    if artifact['type']=='jar':jars.append(str(source));continue
    target=out/source.stem;marker=target/'.verified'
    if not marker.is_file()or marker.read_text()!=artifact['sha256']:
        if target.exists():shutil.rmtree(target)
        target.mkdir(parents=True)
        with zipfile.ZipFile(source)as archive:
            for entry in archive.infolist():
                path=pathlib.PurePosixPath(entry.filename)
                if path.is_absolute()or '..'in path.parts or(entry.external_attr>>16)&0o170000==0o120000:raise SystemExit('Unsafe dependency archive path')
            archive.extractall(target)
        marker.write_text(artifact['sha256'])
    metadata=target/'META-INF/com/android/build/gradle/aar-metadata.properties'
    if metadata.is_file():
        properties=dict(line.split('=',1)for line in metadata.read_text().splitlines()if '='in line)
        if int(properties.get('minCompileSdk','1'))>sdk_api:raise SystemExit('Dependency requires newer compile SDK: '+source.name)
    library=ET.parse(target/'AndroidManifest.xml').getroot();package=library.get('package')
    if not package or not re.fullmatch(r'[A-Za-z_]\w*(?:\.[A-Za-z_]\w*)+',package):raise SystemExit('Dependency namespace missing')
    missing={item.get(android+'name')for item in library.findall('uses-permission')}-permissions
    if missing:raise SystemExit('Review dependency permissions in app manifest: '+str(missing))
    application=library.find('application')
    if application is not None and(list(application)or application.attrib):raise SystemExit('Dependency manifest requires explicit merging: '+package)
    if any((target/'jni').glob('**/*.so')):raise SystemExit('Dependency contains native libraries requiring explicit packaging: '+package)
    if(target/'classes.jar').is_file():jars.append(str(target/'classes.jar'))
    jars.extend(str(p)for p in sorted((target/'libs').glob('*.jar')))
    if(target/'res').is_dir():resources.append(str(target/'res'))
    if(target/'assets').is_dir():assets.append(str(target/'assets'))
    packages.append(package)
cache.mkdir(parents=True,exist_ok=True)
for name,values in [('jars',jars),('resources',resources),('packages',packages),('assets',assets),('dexers',dexers)]:
    (cache/(name+'.txt')).write_text(''.join(value+'\n'for value in values))
print('Verified',len(lock),'pinned media dependencies')
