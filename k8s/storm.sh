#!/bin/sh
# Three copies of the bank in a kind cluster, thousands of purchases, and programs that die in the middle.
# Needs the image last-euro loaded in the cluster, and docker to reach its node.
set -eu
cd "$(dirname "$0")"
k() { kubectl --namespace last-euro "$@"; }

kubectl create namespace last-euro --dry-run=client -o yaml | kubectl apply -f -
kubectl apply -k .
k rollout status statefulset/postgres --timeout=180s
k rollout status deployment/bank --timeout=300s

k delete pod storm --ignore-not-found
k run storm --image=last-euro --image-pull-policy=IfNotPresent --restart=Never --command -- /app/storm/bin/storm http://bank:8080 "${1:-40000}"
k wait --for=condition=Ready pod/storm --timeout=60s

# Sends a signal to the program itself, from outside. Deleting the pod, even by force, would let it say goodbye: finish what it is doing
# and close its connections.
send() {
  pod=$(k get pod -l "app=$2" --field-selector=status.phase=Running -o name | head -1 | cut -d/ -f2)
  node=$(k get pod "$pod" -o jsonpath='{.spec.nodeName}')
  id=$(k get pod "$pod" -o jsonpath='{.status.containerStatuses[0].containerID}' | sed 's|.*://||')
  pid=$(docker exec "$node" crictl inspect --output go-template --template '{{.info.pid}}' "$id")
  docker exec "$node" kill "-$1" "$pid"
  echo "$1 to $pod after: $(k logs storm --tail=1)"
}
# Waits until that many purchases are done, so that every death finds people buying whatever the speed of the machine
bought() {
  for _ in $(seq 300); do
    done=$(k logs storm | grep ' done, ' | tail -1 | cut -d' ' -f1)
    test "${done:-0}" -ge "$1" && return
    test "$(k get pod storm -o jsonpath='{.status.phase}')" = Running || { echo "The storm ended before the deaths did: it proves nothing"; k logs storm; exit 1; }
    sleep 1
  done
  echo "Nobody can buy any more"; k logs storm; exit 1
}
all="${1:-40000}"
bought $((all / 10)); send KILL bank
bought $((all * 2 / 10)); send KILL redis
bought $((all * 3 / 10)); send KILL postgres
# Stopped, not dead: its connections stay open and whatever it had locked stays locked, as when a whole machine hangs
bought $((all * 5 / 10)); send STOP bank
sleep 10; send KILL bank
# And life goes on
bought $((all * 8 / 10))

k wait --for=jsonpath='{.status.containerStatuses[0].state.terminated}' pod/storm --timeout=900s >/dev/null
k logs storm | grep -v ' done, '
test "$(k get pod storm -o jsonpath='{.status.containerStatuses[0].state.terminated.exitCode}')" = 0
