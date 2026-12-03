import { MAX_MEDIA_UPLOAD_BYTES, mediaContentType, sha256Hex, storageUploadErrorMessage, validateMediaFile } from './media-upload';

describe('validateMediaFile', () => {
  const ok = { name: 'card.png', type: 'image/png', size: 1024 };

  it('accepts an allowed type, name and size', () => {
    expect(validateMediaFile(ok)).toBeNull();
    expect(validateMediaFile({ ...ok, type: 'IMAGE/PNG' })).toBeNull();
    expect(validateMediaFile({ name: 'model.glb', type: 'model/gltf-binary', size: 5 })).toBeNull();
  });

  it('rejects empty and oversized files', () => {
    expect(validateMediaFile({ ...ok, size: 0 })).toContain('empty');
    expect(validateMediaFile({ ...ok, size: MAX_MEDIA_UPLOAD_BYTES + 1 })).toContain('50 MB');
    expect(validateMediaFile({ ...ok, size: MAX_MEDIA_UPLOAD_BYTES })).toBeNull();
  });

  it('rejects types outside the allow-list, including SVG and HTML', () => {
    for (const type of ['image/svg+xml', 'text/html', 'application/pdf', '']) {
      expect(validateMediaFile({ ...ok, type })).toContain('Unsupported file type');
    }
  });

  it('accepts a .glb whose browser-reported type is empty and rejects other unknown extensions', () => {
    expect(validateMediaFile({ name: 'model.GLB', type: '', size: 5 })).toBeNull();
    expect(mediaContentType({ name: 'model.glb', type: '' })).toBe('model/gltf-binary');
    expect(validateMediaFile({ name: 'model.bin', type: '', size: 5 })).toContain('Unsupported file type');
  });

  it('rejects Windows reserved names like the backend does', () => {
    for (const name of ['CON.png', 'nul', 'Aux.txt', 'com1.png', 'LPT9.x']) {
      expect(validateMediaFile({ ...ok, name }), name).toContain('reserved');
    }
    expect(validateMediaFile({ ...ok, name: 'console.png' })).toBeNull();
  });

  it('rejects file names the platform would refuse', () => {
    for (const name of ['my card.png', '../x.png', '.hidden.png', 'a..b.png', 'card.', 'a'.repeat(101), 'é.png']) {
      expect(validateMediaFile({ ...ok, name }), name).toContain('file name');
    }
  });
});

describe('sha256Hex', () => {
  it('matches the known SHA-256 of "abc" and of the empty input', async () => {
    expect(await sha256Hex(new Blob(['abc']))).toBe(
      'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad',
    );
    expect(await sha256Hex(new Blob([]))).toBe(
      'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855',
    );
  });
});

describe('storageUploadErrorMessage', () => {
  it('explains the common storage failures', () => {
    expect(storageUploadErrorMessage(0)).toContain('CORS');
    expect(storageUploadErrorMessage(403)).toContain('expired');
    expect(storageUploadErrorMessage(412)).toContain('already uploaded');
    expect(storageUploadErrorMessage(500)).toContain('500');
  });
});
