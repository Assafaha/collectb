/** Mirrors com.example.collectb.audit.model.AuditAction. */
export const AUDIT_ACTIONS = [
  'LOGIN_SUCCEEDED', 'LOGIN_FAILED', 'LOGOUT', 'TOKEN_ISSUED', 'TOKEN_REVOKED', 'MFA_ENROLLED', 'MFA_DISABLED',
  'MFA_SUCCEEDED', 'MFA_FAILED', 'RECOVERY_CODE_USED', 'RECOVERY_CODES_REPLACED', 'USER_CREATED', 'USER_STATUS_CHANGED',
  'USER_RENAMED', 'PASSWORD_CHANGED', 'ROLE_ASSIGNED', 'ROLE_REVOKED', 'ROLE_PERMISSIONS_CHANGED', 'PRIVILEGED_READ',
  'ACCESS_DENIED', 'BRAND_STATUS_CHANGED', 'TEMPLATE_APPROVED', 'TEMPLATE_PUBLISHED', 'TEMPLATE_RETIRED',
  'ADC_ISSUANCE_REQUESTED', 'ADC_ISSUANCE_RETRIED', 'ADC_ISSUANCE_CANCELLED',
];

/** What an entry can be about. */
export const AUDIT_OBJECT_TYPES = [
  'USER', 'COLLECTOR', 'ROLE', 'PERMISSION', 'BRAND', 'TEMPLATE', 'ADC', 'CLIENT', 'ENDPOINT', 'AUDIT_EVENT',
];

const SPECIAL: Record<string, string> = {
  LOGIN_SUCCEEDED: 'Signed in',
  LOGIN_FAILED: 'Sign-in failed',
  LOGOUT: 'Signed out',
  MFA_ENROLLED: 'Second factor set up',
  MFA_DISABLED: 'Second factor removed',
  MFA_SUCCEEDED: 'Second factor accepted',
  MFA_FAILED: 'Second factor refused',
  PRIVILEGED_READ: 'Private data opened',
  ADC_ISSUANCE_REQUESTED: 'Card issue requested',
  ADC_ISSUANCE_RETRIED: 'Card issue tried again',
  ADC_ISSUANCE_CANCELLED: 'Card issue cancelled',
  ADC: 'Card',
  CLIENT: 'Application',
  ENDPOINT: 'API function',
  AUDIT_EVENT: 'Audit log',
  UNKNOWN: 'Not known',
};

/** scopeType as "Scope type". */
export function fieldLabel(field: string): string {
  const words = field.replace(/([A-Z])/g, ' $1').toLowerCase();
  return words.charAt(0).toUpperCase() + words.slice(1);
}

/** TEMPLATE_APPROVED as "Template approved"; a value added later still reads well. */
export function auditLabel(value: string | null | undefined): string {
  if (!value) {
    return '—';
  }
  const words = value.toLowerCase().replaceAll('_', ' ');
  return SPECIAL[value] ?? words.charAt(0).toUpperCase() + words.slice(1);
}
