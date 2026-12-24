// Enumerates the HTTP routes of a Nest application from its controllers' decorator metadata
// (the same enumeration for the route-table and the contract tests).
import { RequestMethod, type INestApplication } from '@nestjs/common';
import { METHOD_METADATA, PATH_METADATA } from '@nestjs/common/constants.js';
import { ModulesContainer } from '@nestjs/core';

import { API_PREFIX, UNPREFIXED_ROUTES } from '../../src/configure-app.js';

export interface Route {
  /** Upper-case HTTP method, such as `GET`. */
  method: string;
  /** The served path, with the global prefix unless the route is excluded from it. */
  path: string;
}

function segments(value: unknown): string[] {
  const values = Array.isArray(value) ? value : [value ?? '/'];
  return values.map((item) => String(item).replace(/^\/+|\/+$/g, ''));
}

export function discoverRoutes(app: INestApplication): Route[] {
  const routes: Route[] = [];
  for (const module of app.get(ModulesContainer).values()) {
    for (const wrapper of module.controllers.values()) {
      const controller = wrapper.metatype as (abstract new (...args: never[]) => unknown) | null;
      if (controller === null) continue;
      const prototype = controller.prototype as Record<string, unknown>;
      for (const name of Object.getOwnPropertyNames(prototype)) {
        const handler = prototype[name];
        if (name === 'constructor' || typeof handler !== 'function') continue;
        const methodPath: unknown = Reflect.getMetadata(PATH_METADATA, handler);
        if (methodPath === undefined) continue;
        const method = Reflect.getMetadata(METHOD_METADATA, handler) as RequestMethod;
        for (const base of segments(Reflect.getMetadata(PATH_METADATA, controller))) {
          for (const own of segments(methodPath)) {
            // V3-09: Nest's `:name` path parameters are written as OpenAPI `{name}` templates.
            const relative = [base, own].filter((part) => part !== '').join('/').replace(/:([A-Za-z_][A-Za-z0-9_]*)/g, '{$1}');
            const unprefixed = UNPREFIXED_ROUTES.some((route) => route.path === relative && route.method === method);
            routes.push({
              method: RequestMethod[method],
              path: unprefixed ? `/${relative}` : `/${[API_PREFIX, relative].filter((part) => part !== '').join('/')}`,
            });
          }
        }
      }
    }
  }
  return routes;
}
