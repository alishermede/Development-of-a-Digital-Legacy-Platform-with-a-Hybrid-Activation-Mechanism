export class MockServer {
  calls: Array<{
    path: string;
    method: string;
    headers: Record<string, string>;
    body: any;
  }>;
  owners: Map<string, any>;
  sessions: Map<string, any>;
  capsules: Map<string, any>;
  persons: Array<any>;
  identities: Map<string, { publicKey: Uint8Array; privateKey: Uint8Array }>;
  settings: any;
  settingsSaved: boolean;
  confirmed: Map<string, string[]>;
  released: Set<string>;
  now: () => number;
  auditEvents: Array<any>;
  rekeyBaseline: Map<string, number>;
  writeDelay: number;
  activation: any;
  failNext: string;
  wrongContentVersion: boolean;
  init(): Promise<this>;
  fixtures(): Record<string, string>;
  expire(): void;
  acceptAll(): void;
  moveTo(state: string): void;
  trustChanged(owner?: any): void;
  k(): number;
  confirm(personId: string): void;
  decline(personId: string): void;
  release(): void;
  fetch: typeof fetch;
}
export function mockPlugin(): any;
