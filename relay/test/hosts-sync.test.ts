import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import { RELAY_HOSTS } from '../src/hosts';

const kotlin = fileURLToPath(new URL(
  '../../app/src/commonMain/kotlin/com/hereliesaz/ideaz/web/RelayRouter.kt', import.meta.url));

describe('host list sync', () => {
  it('matches RelayRouter.RELAY_HOSTS in the app', () => {
    const src = readFileSync(kotlin, 'utf8');
    const block = src.match(/val RELAY_HOSTS: Set<String> = setOf\(([\s\S]*?)\)/);
    expect(block, 'RELAY_HOSTS not found in RelayRouter.kt').not.toBeNull();
    const appHosts = [...block![1].matchAll(/"([^"]+)"/g)].map(m => m[1]).sort();
    expect(appHosts).toEqual([...RELAY_HOSTS].sort());
  });
});
