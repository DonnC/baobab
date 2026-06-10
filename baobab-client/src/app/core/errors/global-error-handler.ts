import { ErrorHandler, Injectable, inject } from '@angular/core';

import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';

@Injectable()
export class GlobalErrorHandler implements ErrorHandler {
  private readonly overlay = inject(OverlayManagerService);

  handleError(error: unknown): void {
    console.error(error);
    this.overlay.showError('Unexpected Error', 'Something went wrong while rendering the desk.');
  }
}
