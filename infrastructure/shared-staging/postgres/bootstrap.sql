\set ON_ERROR_STOP on
-- Run once as the cluster administrator in the maintenance database.
CREATE DATABASE dayflow TEMPLATE template0 ALLOW_CONNECTIONS false;
REVOKE ALL ON DATABASE dayflow FROM PUBLIC;
ALTER DATABASE dayflow ALLOW_CONNECTIONS true;
\connect dayflow
BEGIN;
CREATE ROLE dayflow_migrator NOLOGIN CONNECTION LIMIT 3;
CREATE ROLE dayflow_runtime NOLOGIN CONNECTION LIMIT 12;
ALTER DATABASE dayflow OWNER TO dayflow_migrator;
GRANT CONNECT ON DATABASE dayflow TO dayflow_runtime;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO dayflow_migrator;
GRANT USAGE ON SCHEMA public TO dayflow_runtime;
ALTER DEFAULT PRIVILEGES FOR ROLE dayflow_migrator REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC;
COMMIT;
