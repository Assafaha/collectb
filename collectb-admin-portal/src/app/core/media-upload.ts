/** Largest file the platform accepts (mirrors the backend default; the backend is the authority). */
export const MAX_MEDIA_UPLOAD_BYTES = 50 * 1024 * 1024;

/** Media types a brand may upload (mirrors the backend allow-list; SVG is excluded because it can carry scripts). */
export const ALLOWED_MEDIA_TYPES = [
  'image/png',
  'image/jpeg',
  'image/webp',
  'image/gif',
  'video/mp4',
  'video/webm',
  'model/gltf-binary',
];

const TYPE_BY_EXTENSION: Record<string, string> = { glb: 'model/gltf-binary' };

/** The file's media type; browsers often report an empty type for .glb, so fall back to the extension. */
export function mediaContentType(file: { name: string; type: string }): string {
  const type = file.type.toLowerCase();
  if (type) {
    return type;
  }
  return TYPE_BY_EXTENSION[file.name.split('.').pop()?.toLowerCase() ?? ''] ?? '';
}

/** Returns a user-facing problem with the file, or null if it can be uploaded. */
export function validateMediaFile(file: { name: string; type: string; size: number }): string | null {
  if (file.size <= 0) {
    return 'The selected file is empty.';
  }
  if (file.size > MAX_MEDIA_UPLOAD_BYTES) {
    return `The file is larger than the ${MAX_MEDIA_UPLOAD_BYTES / (1024 * 1024)} MB limit.`;
  }
  if (!ALLOWED_MEDIA_TYPES.includes(mediaContentType(file))) {
    return `Unsupported file type "${file.type || 'unknown'}". Allowed: ${ALLOWED_MEDIA_TYPES.join(', ')}.`;
  }
  if (!/^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$/.test(file.name) || file.name.includes('..') || file.name.endsWith('.')) {
    return 'The file name may only contain letters, digits, ".", "_" and "-" (max 100 characters). Rename the file and try again.';
  }
  if (/^(con|prn|aux|nul|com[1-9]|lpt[1-9])(\..*)?$/i.test(file.name)) {
    return 'That file name is reserved by Windows. Rename the file and try again.';
  }
  return null;
}

/** Lower-case hex SHA-256 of the file, computed in the browser (the platform verifies it after upload). */
export async function sha256Hex(file: Blob): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-256', await file.arrayBuffer());
  return Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, '0')).join('');
}

/** A user-facing message for a failed direct upload to storage. */
export function storageUploadErrorMessage(status: number): string {
  switch (status) {
    case 0:
      return 'The upload could not reach storage (network error or storage CORS is not configured for this origin).';
    case 403:
      return 'Storage rejected the upload: the upload link has expired or the file does not match what was requested. Start the upload again.';
    case 412:
      return 'This file was already uploaded. Start a new upload.';
    default:
      return `Storage rejected the upload (HTTP ${status}).`;
  }
}
