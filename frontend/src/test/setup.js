import '@testing-library/jest-dom/vitest';
import { afterEach } from 'vitest';
import { cleanup } from '@testing-library/react';
import { clearTokens } from '../api.js';

afterEach(() => {
  cleanup();
  clearTokens();
  window.sessionStorage.clear();
});
