// CI only: a simulated instance metadata service (staging-lib.sh, start_metadata).
// Usage: node metadata.mjs <directory>   with the files "mode" (read for every request) and "body".
//   open        every request succeeds, also the one for a token: containers get credentials
//   hop-limit   IMDSv2 with hop limit 1: the token never arrives, and nothing is given without one
//   failing     503, which says nothing about whether containers are kept out
import { readFileSync } from 'node:fs';
import http from 'node:http';
import path from 'node:path';

const [directory] = process.argv.slice(2);
if (process.env.CI !== 'true' || directory === undefined) throw new Error('Requires the disposable CI host');
const read = (name) => readFileSync(path.join(directory, name), 'utf8').trim();

http.createServer((request, response) => {
  const mode = read('mode');
  if (mode === 'hop-limit' && request.method === 'PUT') return;
  response.statusCode = { open: 200, 'hop-limit': 401, failing: 503 }[mode];
  response.end(read('body'));
}).listen(80, '169.254.169.254');
