#!/bin/sh
# Three copies of the bank in the cluster of the current context, thousands of purchases, and copies killed in the middle.
# Needs the image last-euro loaded in the cluster.
set -eu
cd "$(dirname "$0")"
k() { kubectl --namespace last-euro "$@"; }

kubectl create namespace last-euro --dry-run=client -o yaml | kubectl apply -f -
kubectl apply -k .
k rollout status statefulset/postgres --timeout=180s
k rollout status deployment/bank --timeout=300s

k delete pod storm --ignore-not-found
k run storm --image=last-euro --image-pull-policy=IfNotPresent --restart=Never --command -- /app/storm/bin/storm http://bank:8080 "${1:-20000}"
k wait --for=condition=Ready pod/storm --timeout=60s

# --grace-period=0 --force: no warning, as when a machine dies
kill_one() { k delete pod "$(k get pod -l "app=$1" -o name | head -1 | cut -d/ -f2)" --grace-period=0 --force; }
sleep 5; kill_one bank
sleep 5; kill_one redis
sleep 5; kill_one bank
sleep 5; kill_one postgres
echo "Still buying: $(k get pod storm -o jsonpath='{.status.phase}')"

k wait --for=jsonpath='{.status.containerStatuses[0].state.terminated}' pod/storm --timeout=600s >/dev/null
k logs storm
test "$(k get pod storm -o jsonpath='{.status.containerStatuses[0].state.terminated.exitCode}')" = 0
