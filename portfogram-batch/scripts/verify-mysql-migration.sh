#!/usr/bin/env bash
# Only the disposable MySQL container below receives test data.
set -euo pipefail
jar=(portfogram-batch/build/libs/*.jar)
[[ ${#jar[@]} == 1 && -f ${jar[0]} ]] || { echo 'Run :portfogram-batch:bootJar first' >&2; exit 1; }
log=$(mktemp)
export MYSQL_ROOT_PASSWORD="$(openssl rand -hex 24)"
container=$(docker run -d --rm -p 127.0.0.1::3306 -e MYSQL_ROOT_PASSWORD -e MYSQL_DATABASE=portfogram mysql:8.4)
trap 'docker rm -f "$container" >/dev/null; rm -f "$log"' EXIT
sql() {
  docker exec -i "$container" sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysql -h 127.0.0.1 -uroot -NB portfogram' <<< "$1"
}
for i in {1..90}; do
  if sql 'SELECT 1' >/dev/null 2>&1; then break; fi
  sleep 1
done
sql 'CREATE TABLE user (id BIGINT PRIMARY KEY); INSERT INTO user VALUES (1), (2);'
port=$(docker port "$container" 3306/tcp | cut -d: -f2)
export SPRING_DATASOURCE_URL="jdbc:mysql://127.0.0.1:$port/portfogram?sslMode=DISABLED&allowPublicKeyRetrieval=true"
export SPRING_DATASOURCE_USERNAME=root SPRING_DATASOURCE_PASSWORD="$MYSQL_ROOT_PASSWORD"
export SPRING_DATA_REDIS_PASSWORD='' JWT_SECRET="$(openssl rand -base64 32)" JWT_REFRESH_SECRET="$(openssl rand -base64 32)"

run_batch() {
  java -jar "${jar[0]}" --spring.batch.job.name=portfolioStatsSummaryJob >"$log" 2>&1
}
succeed() {
  run_batch || { tail -25 "$log" >&2; exit 1; }
  grep -q 'totalUsers=2' "$log"
}
reject() {
  if run_batch; then echo "Expected startup failure: $1" >&2; exit 1; fi
  grep -qF "$1" "$log" || { tail -25 "$log" >&2; exit 1; }
  [[ $(sql 'SELECT COUNT(*) FROM BATCH_JOB_EXECUTION') == 1 ]]
  [[ $(sql 'SELECT ID FROM BATCH_JOB_SEQ') == 1 ]]
  echo "PASS rejected: ${2:-$1}"
}

succeed
[[ $(sql 'SELECT ID FROM BATCH_JOB_INSTANCE_SEQ') == 1 ]]
context=$(sql 'SELECT SHORT_CONTEXT FROM BATCH_JOB_EXECUTION_CONTEXT WHERE JOB_EXECUTION_ID=1')
[[ -n "$context" ]]
echo 'PASS initialized empty MySQL schema'

# The v5 and v6 MySQL schemas differ in the name of the job instance sequence.
sql 'CREATE TABLE BATCH_JOB_SEQ LIKE BATCH_JOB_INSTANCE_SEQ;
     INSERT INTO BATCH_JOB_SEQ SELECT * FROM BATCH_JOB_INSTANCE_SEQ;'
reject 'Incomplete or conflicting'
sql 'DROP TABLE BATCH_JOB_INSTANCE_SEQ; UPDATE BATCH_JOB_EXECUTION SET STATUS="STARTED";'
reject 'Resolve unfinished' 'STARTED execution'
sql 'UPDATE BATCH_JOB_EXECUTION SET STATUS="FAILED";'
reject 'Resolve unfinished' 'FAILED execution'
sql 'UPDATE BATCH_JOB_EXECUTION SET STATUS="COMPLETED";'
succeed
[[ $(sql "SHOW TABLES LIKE 'BATCH_JOB_SEQ'") == "" ]]
[[ $(sql 'SELECT ID FROM BATCH_JOB_INSTANCE_SEQ') == 2 ]]
echo 'PASS migrated v5 sequence and continued the job'

# Once migrated, normal runs must work without DDL privileges.
export SPRING_DATASOURCE_USERNAME=batch_dml
export SPRING_DATASOURCE_PASSWORD="$(openssl rand -hex 24)"
sql "CREATE USER 'batch_dml'@'%' IDENTIFIED BY '$SPRING_DATASOURCE_PASSWORD';
     GRANT SELECT, INSERT, UPDATE, DELETE ON portfogram.* TO 'batch_dml'@'%';"
succeed
[[ $(sql 'SELECT ID FROM BATCH_JOB_INSTANCE_SEQ') == 3 ]]
[[ $(sql 'SELECT SHORT_CONTEXT FROM BATCH_JOB_EXECUTION_CONTEXT WHERE JOB_EXECUTION_ID=1') == "$context" ]]
[[ $(sql "SELECT GROUP_CONCAT(PARAMETER_VALUE ORDER BY JOB_EXECUTION_ID) FROM BATCH_JOB_EXECUTION_PARAMS WHERE PARAMETER_NAME='run.id'") == 1,2,3 ]]
[[ $(sql "SELECT COUNT(*) FROM BATCH_JOB_EXECUTION WHERE STATUS='COMPLETED'") == 3 ]]
echo 'PASS retained execution history and run.id 1,2,3 without further DDL'
