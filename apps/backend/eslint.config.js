// ESLint flat configuration for the backend source, tests and scripts.
import js from '@eslint/js';
import { defineConfig, globalIgnores } from 'eslint/config';
import tseslint from 'typescript-eslint';

export default defineConfig(
  globalIgnores(['dist/', 'dist-test/', 'src/generated/']),
  js.configs.recommended,
  tseslint.configs.recommended,
  tseslint.configs.strict,
  {
    rules: {
      // NestJS modules are decorated classes that may have no members.
      '@typescript-eslint/no-extraneous-class': ['error', { allowWithDecorator: true }],
    },
  },
);
