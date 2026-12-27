// Google sends the reader back here with a short-lived access pass in the address. Take it out of there before anything else.
'use strict';
(() => {
  const back = new URLSearchParams(location.hash.slice(1));
  if (!back.has('access_token') && !back.has('error')) return;
  const mine = back.get('state') && back.get('state') === sessionStorage.elioState;
  history.replaceState(null, '', location.pathname + (mine && sessionStorage.elioAt || ''));
  delete sessionStorage.elioState; delete sessionStorage.elioAt;
  if (!mine) return;
  if (back.has('error')) { sessionStorage.elioError = back.get('error'); return; }
  if (!(back.get('scope') || '').includes('auth/drive.file')) { sessionStorage.elioError = 'no_drive'; return; }
  sessionStorage.elioToken = back.get('access_token');
  sessionStorage.elioUntil = Date.now() + 1000 * (Number(back.get('expires_in')) - 90);
  delete sessionStorage.elioError;
})();
