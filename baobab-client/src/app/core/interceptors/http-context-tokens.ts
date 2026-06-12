import { HttpContext, HttpContextToken } from '@angular/common/http';

export const SILENT_HTTP_ERROR = new HttpContextToken<boolean>(() => false);

export const silentHttpContext = (): HttpContext => new HttpContext().set(SILENT_HTTP_ERROR, true);
