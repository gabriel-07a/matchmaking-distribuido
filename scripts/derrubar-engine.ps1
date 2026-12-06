param([string]$engine = "matchmaker-engine-1")

$alvo = kubectl get pods -l app=$engine -o jsonpath='{.items[0].metadata.name}'
Write-Host "=== Derrubando pod $alvo ==="
kubectl delete pod $alvo

Start-Sleep -Seconds 3
Write-Host "=== Estado logo apos a queda ==="
kubectl get pods -l app=$engine

Write-Host "=== Aguardando recriacao ==="
Start-Sleep -Seconds 5
kubectl wait --for=condition=Ready pod -l app=$engine --timeout=90s

Write-Host "=== Estado final ==="
kubectl get pods -l app=$engine -o wide

Write-Host "=== Log do router (balanceamento e falhas) ==="
kubectl logs deploy/match-router --tail=40 | findstr "CHEIO transbordo falha"
