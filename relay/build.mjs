// Copy the relay into the APK's assets.
//
// The relay is one file with no dependencies, run by Termux's own `node`. It ships as an asset so the
// app can write it into shared storage on request; there is no npm install step on the phone for it.
// `test/build.test.mjs` fails when the asset and this source disagree, which is what stops a stale
// copy from being installed on a device.

import { copyFileSync, mkdirSync, readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
export const SOURCE = resolve(here, 'pi-relay.mjs');
export const ASSET = resolve(here, '..', 'app', 'src', 'main', 'assets', 'pi-relay', 'pi-relay.mjs');

mkdirSync(dirname(ASSET), { recursive: true });
copyFileSync(SOURCE, ASSET);
const bytes = readFileSync(ASSET).length;
process.stdout.write(`  ${ASSET.replace(`${resolve(here, '..')}/`, '')}  ${(bytes / 1024).toFixed(1)}kb\n`);
