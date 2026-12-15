import { ErrorHandler, Injectable, inject } from '@angular/core';

import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';

@Injectable()
export class GlobalErrorHandler implements ErrorHandler {
  private readonly overlay = inject(OverlayManagerService);

  handleError(error: unknown): void {
    console.error(error);
    this.overlay.showError('Unexpected Error', this.resolveMessage(error));
  }

  private resolveMessage(error: unknown): string {
    if (typeof error === 'string' && error.trim().length > 0) {
      return error;
    }

    if (error instanceof Error && error.message.trim().length > 0) {
      return error.message;
    }

    const candidate = error as { message?: unknown; error?: { message?: unknown } };
    if (typeof candidate?.error?.message === 'string' && candidate.error.message.trim().length > 0) {
      return candidate.error.message;
    }
    if (typeof candidate?.message === 'string' && candidate.message.trim().length > 0) {
      return candidate.message;
    }

    return 'Something went wrong while rendering the desk.';
  }
}
