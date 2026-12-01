/**
 * Destination hosts the relay forwards to. The app's copy is
 * RelayRouter.RELAY_HOSTS (app/src/commonMain/.../web/RelayRouter.kt);
 * test/hosts-sync.test.ts parses that file and fails when the two differ.
 */
export const RELAY_HOSTS = [
  'api.openai.com',
  'api.anthropic.com',
  'generativelanguage.googleapis.com',
  'api.groq.com',
  'api.cerebras.ai',
  'api.mistral.ai',
  'api.deepseek.com',
  'router.huggingface.co',
  'api.kilo.ai',
  'api.llm7.io',
  'oai.endpoints.kepler.ai.cloud.ovh.net',
  'github.com',
] as const;
