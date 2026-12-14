"""Bounded own-artifact transfers using Colab's ordinary browser download flow.

The comm/download implementation follows googlecolab/colabtools files.py
(Google Inc., Apache-2.0). Eight-MiB messages reduce round trips; each download
is limited to 512 MiB to bound the browser's in-memory Blob allocation.
No public server, Drive permission or credentials are involved.
"""
import hashlib
import json
from pathlib import Path
import uuid

ROOT = Path('/content/adis-owned-finetune')
MAXIMUM = 512 * 1024**2


def sha(path):
    value = hashlib.sha256()
    with path.open('rb') as stream:
        while block := stream.read(4 * 1024**2):
            value.update(block)
    return value.hexdigest()


def own_file(relative):
    path = (ROOT / relative).resolve()
    if not path.is_relative_to(ROOT.resolve()) or path.is_symlink() or not path.is_file():
        raise ValueError('Only regular artifacts in this training run may be transferred')
    return path


def download(relative):
    import IPython
    from IPython.display import Javascript, display
    path = own_file(relative)
    size = path.stat().st_size
    if not 0 < size <= MAXIMUM:
        raise ValueError('Split large artifacts into at most 512-MiB files first')
    manager = IPython.get_ipython().kernel.comm_manager
    identifier = 'adis_download_' + uuid.uuid4().hex

    def opened(comm, unused):
        stream = path.open('rb')

        def message(unused):
            chunk = stream.read(8 * 1024**2)
            if chunk:
                comm.send({}, None, [chunk])
            else:
                comm.close()
                stream.close()
                manager.unregister_target(identifier, opened)

        comm.on_msg(message)

    manager.register_target(identifier, opened)
    display(Javascript('''
    async function adisDownload(id, filename, size) {
      if (!google.colab.kernel.accessAllowed) return;
      const row = document.createElement('div');
      const label = document.createElement('label');
      label.textContent = 'ADIS download: ' + filename + ' ';
      const progress = document.createElement('progress');
      progress.max = size;
      progress.value = 0;
      row.append(label, progress);
      document.body.appendChild(row);
      const buffers = [];
      let total = 0;
      const channel = await google.colab.kernel.comms.open(id);
      channel.send({});
      for await (const message of channel.messages) {
        channel.send({});
        if (message.buffers) for (const buffer of message.buffers) {
          buffers.push(buffer);
          total += buffer.byteLength;
          progress.value = total;
        }
      }
      if (total !== size) throw new Error('Incomplete ADIS artifact transfer');
      const url = URL.createObjectURL(new Blob(buffers, {type: 'application/octet-stream'}));
      const link = document.createElement('a');
      link.href = url;
      link.download = filename;
      link.textContent = 'Save ' + filename;
      row.appendChild(link);
      link.click();
      label.textContent = 'ADIS download ready: ' + filename + ' ';
    }
    '''))
    display(Javascript('adisDownload(' + ','.join(map(json.dumps, (identifier, path.name, size))) + ')'))
    metadata = {'relativePath': relative, 'bytes': size, 'sha256': sha(path)}
    print('ADIS_BROWSER_DOWNLOAD', json.dumps(metadata), flush=True)
    return metadata


def split_export():
    manifest_path = own_file('result/training_manifest.json')
    manifest = json.loads(manifest_path.read_text())
    if not manifest.get('domainQualityGatePassed') or manifest.get('optimizerSteps') != 256:
        raise ValueError('Only a completed validated training export may be transferred')
    folder = ROOT / 'model-transfer-cache'
    folder.mkdir(exist_ok=True)
    records = []
    for item in manifest['ggufFiles']:
        source = own_file('result/' + item['relativePath'])
        if source.stat().st_size != item['bytes'] or sha(source) != item['sha256']:
            raise ValueError('Export changed before transfer')
        parts = []
        with source.open('rb') as stream:
            index = 0
            while block := stream.read(MAXIMUM):
                part = folder / (source.name + '.part-' + str(index).zfill(4))
                digest = hashlib.sha256(block).hexdigest()
                if part.exists():
                    if part.stat().st_size != len(block) or sha(part) != digest:
                        raise ValueError('Existing transfer part differs')
                else:
                    part.write_bytes(block)
                parts.append({'relativePath': part.relative_to(ROOT).as_posix(), 'name': part.name,
                              'bytes': len(block), 'sha256': digest, 'index': index})
                index += 1
        records.append({**item, 'parts': parts})
    record = {'files': records, 'trainingManifest': manifest}
    (folder / 'transfer-manifest.json').write_text(json.dumps(record, indent=2))
    print('ADIS_MODEL_TRANSFER_MANIFEST', json.dumps(record), flush=True)
    return record
