// The home screen is the one from the Android app. It talks to app.js the way it talks to the app there.
'use strict';
window.ElioHome = { waiting: [], act(message) { this.waiting.push(JSON.parse(message)); } };
window.closeWindow = window.close.bind(window);      // home.js has a close() of its own
