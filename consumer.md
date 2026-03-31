# Cadastral Data Space: Consumer Node Deployment

This repository contains the deployment configuration for the EDC Consumer node, designed to negotiate and pull spatial data from the remote Provider over the Dataspace Protocol.

## 1. Docker Deployment (`docker-compose.yml`)

**CRITICAL:** Replace `<YOUR_CONSUMER_AZURE_PUBLIC_IP>` with your VM's Public IP so the Provider's state machine can reply to your negotiation requests.

```yaml
version: "3.8"

services:
  consumer-connector:
    image: your-username/edc-consumer-connector:latest
    environment:
      - EDC_PARTICIPANT_ID=consumer
      - EDC_API_AUTH_KEY=password
      - EDC_MOCK_REGION=DE
      - WEB_HTTP_PORT=29191
      - WEB_HTTP_PATH=/api
      - WEB_HTTP_CONTROL_PORT=29192
      - WEB_HTTP_CONTROL_PATH=/control
      - WEB_HTTP_MANAGEMENT_PORT=29193
      - WEB_HTTP_MANAGEMENT_PATH=/management
      - WEB_HTTP_PROTOCOL_PORT=29194
      - WEB_HTTP_PROTOCOL_PATH=/protocol
      - WEB_HTTP_VERSION_PORT=29195
      - WEB_HTTP_VERSION_PATH=/version
      - WEB_HTTP_PUBLIC_PORT=29291
      - WEB_HTTP_PUBLIC_PATH=/public

      # Network Routing (Replace with Public IP)
      - EDC_DSP_CALLBACK_ADDRESS=http://<YOUR_CONSUMER_AZURE_PUBLIC_IP>:29194/protocol
      - EDC_DATAPLANE_PROXY_PUBLIC_ENDPOINT=http://<YOUR_CONSUMER_AZURE_PUBLIC_IP>:29291/public

      - EDC_TRANSFER_PROXY_TOKEN_SIGNER_PRIVATEKEY_ALIAS=private-key
      - EDC_TRANSFER_PROXY_TOKEN_VERIFIER_PUBLICKEY_ALIAS=public-key
    ports:
      - "29193:29193"
      - "29194:29194"
```

## 2. Data Pull Script (`consumer-pull.sh`)

This script triggers the DSP state machines. **CRITICAL:** Update `PROVIDER_IP` with the other company's Azure VM IP address.

```bash
#!/bin/bash
CONSUMER_API="http://localhost:29193/management/v3"
API_KEY="password"

# --- UPDATE THIS ---
PROVIDER_IP="<PROVIDER_AZURE_PUBLIC_IP>"
# -------------------

PROVIDER_PROTOCOL_URL="http://${PROVIDER_IP}:19194/protocol"
PROXY_URL="http://${PROVIDER_IP}:19291/public"

echo "0. Fetching Dataset from Catalog..."
DATASET_RES=$(curl -s -X POST "$CONSUMER_API/catalog/dataset/request" -H "X-Api-Key: $API_KEY" -H "Content-Type: application/json" -d '{
    "@context": { "@vocab": "https://w3id.org/edc/v0.0.1/ns/" },
    "@type": "DatasetRequest",
    "@id": "cadastral-asset-01",
    "counterPartyAddress": "'$PROVIDER_PROTOCOL_URL'",
    "protocol": "dataspace-protocol-http"
}')
OFFER_ID=$(echo $DATASET_RES | jq -r '."odrl:hasPolicy"."@id"')

echo "1. Negotiating..."
NEGOTIATION_RES=$(curl -s -X POST "$CONSUMER_API/contractnegotiations" -H "X-Api-Key: $API_KEY" -H "Content-Type: application/json" -d '{
    "@context": { "@vocab": "[https://w3id.org/edc/v0.0.1/ns/](https://w3id.org/edc/v0.0.1/ns/)" },
    "@type": "ContractRequest",
    "counterPartyAddress": "'$PROVIDER_PROTOCOL_URL'",
    "protocol": "dataspace-protocol-http",
    "policy": { "@context": "[http://www.w3.org/ns/odrl.jsonld](http://www.w3.org/ns/odrl.jsonld)", "@id": "'$OFFER_ID'", "@type": "Offer", "assigner": "provider", "target": "cadastral-asset-01" }
}')
NEGOTIATION_ID=$(echo $NEGOTIATION_RES | jq -r '."@id"')

STATE=""
while [ "$STATE" != "FINALIZED" ]; do
    sleep 2
    STATE_RES=$(curl -s -X GET "$CONSUMER_API/contractnegotiations/$NEGOTIATION_ID" -H "X-Api-Key: $API_KEY")
    STATE=$(echo $STATE_RES | jq -r '.state')
done
AGREEMENT_ID=$(echo $STATE_RES | jq -r '.contractAgreementId')

echo "2. Transferring..."
TRANSFER_RES=$(curl -s -X POST "$CONSUMER_API/transferprocesses" -H "X-Api-Key: $API_KEY" -H "Content-Type: application/json" -d '{
    "@context": { "@vocab": "[https://w3id.org/edc/v0.0.1/ns/](https://w3id.org/edc/v0.0.1/ns/)" },
    "@type": "TransferRequestDto",
    "connectorId": "provider",
    "counterPartyAddress": "'$PROVIDER_PROTOCOL_URL'",
    "contractId": "'$AGREEMENT_ID'",
    "protocol": "dataspace-protocol-http",
    "transferType": "HttpData-PULL"
}')
TRANSFER_ID=$(echo $TRANSFER_RES | jq -r '."@id"')

T_STATE=""
while [ "$T_STATE" != "STARTED" ]; do
    sleep 2
    T_STATE_RES=$(curl -s -X GET "$CONSUMER_API/transferprocesses/$TRANSFER_ID" -H "X-Api-Key: $API_KEY")
    T_STATE=$(echo $T_STATE_RES | jq -r '.state')
done

echo "3. Fetching EDR..."
EDR_RES=$(curl -s -X GET "$CONSUMER_API/edrs/$TRANSFER_ID/dataaddress" -H "X-Api-Key: $API_KEY")
TOKEN=$(echo $EDR_RES | jq -r '.authorization')

echo "4. Downloading Cadastral Data..."
curl -s -X GET "$PROXY_URL" -H "Authorization: $TOKEN" | jq .
```

## Execution

```bash
sudo docker-compose up -d
chmod +x consumer-pull.sh
# Ensure the Provider has run their setup script first, then run:
./consumer-pull.sh
```
