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
  trustChanged(): void;
  fetch: typeof fetch;
}
export function mockPlugin(): any;
