import mongoose, { Schema, type Model } from 'mongoose';
import { STUDENT_STATUSES, type StudentStatus } from './types';

export interface StudentEntry {
  studentId: string;
  contactNumber: string;
  name: string;
  class: string;
  section: string;
  smsSent: boolean;
  status: StudentStatus;
  attempts: number;
  error: string | null;
  sentAt: Date | null;
  /** SMS parts reserved when this entry was claimed. */
  parts: number;
  claimedAt: Date | null;
}

export interface BatchDoc {
  _id: mongoose.Types.ObjectId;
  date: string;
  autoStartedAt: Date | null;
  info: StudentEntry[];
  createdAt: Date;
  updatedAt: Date;
}

export interface UsageDoc {
  _id: mongoose.Types.ObjectId;
  date: string;
  parts: number;
  lockedUntil: Date | null;
  lockId: string | null;
  createdAt: Date;
  updatedAt: Date;
}

export interface DeviceDoc {
  _id: mongoose.Types.ObjectId;
  token: string;
  label: string | null;
  platform: 'android';
  createdAt: Date;
  updatedAt: Date;
}

const StudentEntrySchema = new Schema<StudentEntry>(
  {
    studentId: { type: String, required: true },
    contactNumber: { type: String, required: true },
    name: { type: String, required: true, default: '' },
    class: { type: String, required: true, default: '' },
    section: { type: String, required: true, default: '' },
    smsSent: { type: Boolean, required: true, default: false },
    status: { type: String, enum: STUDENT_STATUSES, required: true, default: 'queued' },
    attempts: { type: Number, required: true, default: 0 },
    error: { type: String, default: null },
    sentAt: { type: Date, default: null },
    parts: { type: Number, required: true, default: 0 },
    claimedAt: { type: Date, default: null },
  },
  { _id: false },
);

const BatchSchema = new Schema<BatchDoc>(
  {
    date: { type: String, required: true, unique: true, index: true },
    autoStartedAt: { type: Date, default: null },
    info: { type: [StudentEntrySchema], default: [] },
  },
  { timestamps: true, collection: 'batches' },
);

// Batches (and everything in them) are removed 30 days after creation.
BatchSchema.index({ createdAt: 1 }, { expireAfterSeconds: 30 * 24 * 60 * 60 });

const UsageSchema = new Schema<UsageDoc>(
  {
    date: { type: String, required: true, unique: true, index: true },
    parts: { type: Number, required: true, default: 0 },
    lockedUntil: { type: Date, default: null },
    lockId: { type: String, default: null },
  },
  { timestamps: true, collection: 'usage' },
);

const DeviceSchema = new Schema<DeviceDoc>(
  {
    token: { type: String, required: true, unique: true },
    label: { type: String, default: null },
    platform: { type: String, enum: ['android'], default: 'android' },
  },
  { timestamps: true, collection: 'devices' },
);

export const Batch: Model<BatchDoc> =
  (mongoose.models['Batch'] as Model<BatchDoc> | undefined) ??
  mongoose.model<BatchDoc>('Batch', BatchSchema);

export const Usage: Model<UsageDoc> =
  (mongoose.models['Usage'] as Model<UsageDoc> | undefined) ??
  mongoose.model<UsageDoc>('Usage', UsageSchema);

export const Device: Model<DeviceDoc> =
  (mongoose.models['Device'] as Model<DeviceDoc> | undefined) ??
  mongoose.model<DeviceDoc>('Device', DeviceSchema);

export async function ensureIndexes(): Promise<void> {
  await Promise.all([Batch.init(), Usage.init(), Device.init()]);
}
