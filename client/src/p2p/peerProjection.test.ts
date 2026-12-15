import 'fake-indexeddb/auto';
import { beforeEach, describe, expect, it } from 'vitest';
import { __resetDbForTests, enqueue } from '../offline/queue';
import { listPeerHandedOffItems } from './peerProjection';

describe('peerProjection (Proposal §1.6 / §2.8)', () => {
  beforeEach(async () => {
    __resetDbForTests();
    await new Promise<void>((resolve) => {
      const req = indexedDB.deleteDatabase('der-offline-v1');
      req.onsuccess = () => resolve();
      req.onerror = () => resolve();
      req.onblocked = () => resolve();
    });
  });

  it('projects buffered peer-handoff queue entries for offline Peer B continuation', async () => {
    await enqueue({
      kind: 'peer-handoff',
      url: '/edge-api/v1/workflows/runs/run-123/steps/step-1/contribute',
      body: {
        runId: 'run-123',
        workflowId: 'wf-anc',
        businessKey: 'ANC-001',
        stepId: 'step-1',
        nextStep: 'step-2',
        payload: { bp: '120/80' },
      },
      sourceDevice: 'device-A',
      userId: 'user-A',
    });

    const items = await listPeerHandedOffItems();
    expect(items).toHaveLength(1);
    expect(items[0]!.runId).toBe('run-123');
    expect(items[0]!.nextStep).toBe('step-2');
    expect(items[0]!.sourceDevice).toBe('device-A');
    expect(items[0]!.operationId).toBeTruthy();
  });
});
