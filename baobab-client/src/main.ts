import { bootstrapApplication } from '@angular/platform-browser';
import { appConfig } from './app/app.config';
import { App } from './app/app';

declare global {
  interface Window {
    MonacoEnvironment?: {
      baseUrl?: string;
      getWorkerUrl?: (workerId: string, label: string) => string;
    };
  }
}

if (typeof window !== 'undefined') {
  const monacoBaseRoot = `${window.location.origin}/assets/monaco-editor`;
  window.MonacoEnvironment = {
    ...window.MonacoEnvironment,
    baseUrl: `${monacoBaseRoot}/`,
    getWorkerUrl: (_workerId: string, label: string) => {
      const bootstrap = `
        self.MonacoEnvironment = { baseUrl: '${monacoBaseRoot}/' };
        self.monacoWorkerLabel = '${label}';
        importScripts('${monacoBaseRoot}/vs/base/worker/workerMain.js');
      `;
      return `data:text/javascript;charset=utf-8,${encodeURIComponent(bootstrap)}`;
    }
  };
}

bootstrapApplication(App, appConfig)
  .catch((err) => console.error(err));
