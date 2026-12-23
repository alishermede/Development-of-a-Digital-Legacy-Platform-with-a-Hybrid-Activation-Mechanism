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
  miniPublicKey: string;
  miniKeyLost: boolean;
  miniInvitationUsed: boolean;
  miniCapsule: any;
  miniTrusted: any;
  miniSetup(setup: {
    capsule?: {
      id: string;
      keyVersion: number;
      encryptedTitle: string;
      content: string;
      k: number;
      persons: { id: string; sealedShare?: string; canSend: boolean }[];
    };
    trusted?: {
      personId: string;
      state: "AWAITING_CONFIRMATION" | "WAITING_PERIOD" | "RELEASED";
      activationId: string;
      capsules: unknown[];
    };
    verified?: boolean;
  }): void;
  miniNewShare(personId: string, sealedShare: string): void;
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
  expireInvitation(personId: string): void;
  release(): void;
  fetch: typeof fetch;
}
export function mockPlugin(): any;
