export const STUDENT_STATUSES = [
  'queued',
  'sending',
  'sent',
  'failed',
  'unknown',
  'to_call',
  'contacted',
] as const;

export type StudentStatus = (typeof STUDENT_STATUSES)[number];

export type ResultStatus = 'sent' | 'failed' | 'unknown';
