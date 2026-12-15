import { HttpContext, HttpContextToken } from '@angular/common/http';

export const SILENT_HTTP_ERROR = new HttpContextToken<boolean>(() => false);

/** The caller offers its own way out when the record changed since it was loaded; other errors still show. */
export const HANDLES_RECORD_CONFLICT = new HttpContextToken<boolean>(() => false);

export const silentHttpContext = (): HttpContext => new HttpContext().set(SILENT_HTTP_ERROR, true);
