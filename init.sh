#!/bin/bash

# ==========================================
# EDC Automated Consumer Pull Setup Script
# ==========================================

# Configuration Variables
PROVIDER_API="http://localhost:19193/management/v3"
CONSUMER_API="http://localhost:29193/management/v3"
PROXY_URL="http://localhost:19291/public"
API_KEY="password"
ASSET_ID="cadastral-asset-01"
ACCESS_POLICY_ID="cadastral-access-policy"
CONTRACT_POLICY_ID="cadastral-contract-policy"
CONTRACT_DEF_ID="cadastral-contract-def"

echo "🚀 Starting automated EDC setup for Cadastral Geodata..."

# ------------------------------------------
# 1. PROVIDER SETUP
# ------------------------------------------
echo -e "\n📦 1. Creating Data Asset on Provider..."
curl -s -X POST "$PROVIDER_API/assets" \
  -H "X-Api-Key: $API_KEY" \
  -H "Content-Type: application/json" \
  -d '{
    "@context": { "@vocab": "https://w3id.org/edc/v0.0.1/ns/" },
    "@id": "'$ASSET_ID'",
    "properties": {
      "name": "Anonymized Cadastral Parcels",
      "anonymizationMethod": "donut + cons geo indist"
    },
    "dataAddress": {
      "type": "HttpData",
      "baseUrl": "http://postgrest:3000/anonymized_parcels"
    }
  }' > /dev/null
echo "✓ Asset created."

echo "📜 2a. Creating Access Policy (Permission: use) on Provider..."
curl -s -X POST "$PROVIDER_API/policydefinitions" \
  -H "X-Api-Key: $API_KEY" \
  -H "Content-Type: application/json" \
  -d '{
    "@context": {
      "@vocab": "https://w3id.org/edc/v0.0.1/ns/",
      "odrl": "http://www.w3.org/ns/odrl/2/"
    },
    "@id": "'$ACCESS_POLICY_ID'",
    "policy": {
      "@context": "http://www.w3.org/ns/odrl.jsonld",
      "@type": "Set",
      "permission": [{ "action": "use" }],
      "prohibition": [],
      "obligation": []
    }
  }' > /dev/null
echo "✓ Access Policy created."

echo "📜 2b. Creating Contract Policy (Prohibition: distribute + Duty: delete/P30D) on Provider..."
curl -s -X POST "$PROVIDER_API/policydefinitions" \
  -H "X-Api-Key: $API_KEY" \
  -H "Content-Type: application/json" \
  -d '{
    "@context": {
      "@vocab": "https://w3id.org/edc/v0.0.1/ns/",
      "odrl": "http://www.w3.org/ns/odrl/2/"
    },
    "@id": "'$CONTRACT_POLICY_ID'",
    "policy": {
      "@context": "http://www.w3.org/ns/odrl.jsonld",
      "@type": "Set",
      "permission": [],
      "prohibition": [
        {
          "action": "odrl:distribute",
          "constraint": [
            {
              "leftOperand": "odrl:distribute",
              "operator": "odrl:eq",
              "rightOperand": "true"
            }
          ]
        }
      ],
      "obligation": [
        {
          "action": "odrl:delete",
          "constraint": [
            {
              "leftOperand": "odrl:timeElapsed",
              "operator": "odrl:eq",
              "rightOperand": "P30D"
            }
          ]
        }
      ]
    }
  }' > /dev/null
echo "✓ Contract Policy created  (no-redistribution clause + 30-day deletion obligation)."

echo "🤝 3. Creating Contract Definition on Provider..."
curl -s -X POST "$PROVIDER_API/contractdefinitions" \
  -H "X-Api-Key: $API_KEY" \
  -H "Content-Type: application/json" \
  -d '{
    "@context": { "@vocab": "https://w3id.org/edc/v0.0.1/ns/" },
    "@id": "'$CONTRACT_DEF_ID'",
    "accessPolicyId": "'$ACCESS_POLICY_ID'",
    "contractPolicyId": "'$CONTRACT_POLICY_ID'",
    "assetsSelector": []
  }' > /dev/null
echo "✓ Contract Definition created (accessPolicy='$ACCESS_POLICY_ID', contractPolicy='$CONTRACT_POLICY_ID')."

# ------------------------------------------
# 2. CONSUMER NEGOTIATION
# ------------------------------------------
echo -e "\n🔄 4. Initiating Contract Negotiation from Consumer..."
NEGOTIATION_RES=$(curl -s -X POST "$CONSUMER_API/contractnegotiations" \
  -H "X-Api-Key: $API_KEY" \
  -H "Content-Type: application/json" \
  -d '{
    "@context": { "@vocab": "https://w3id.org/edc/v0.0.1/ns/" },
    "@type": "ContractRequest",
    "counterPartyAddress": "http://provider-connector:19194/protocol",
    "protocol": "dataspace-protocol-http",
    "policy": {
      "@context": "http://www.w3.org/ns/odrl.jsonld",
      "@id": "'$CONTRACT_POLICY_ID'",
      "@type": "Offer",
      "target": "'$ASSET_ID'"
    }
  }')

NEGOTIATION_ID=$(echo $NEGOTIATION_RES | jq -r '."@id"')
echo "✓ Negotiation started with ID: $NEGOTIATION_ID"

echo "⏳ Waiting for negotiation to finalize..."
STATE=""
while [ "$STATE" != "FINALIZED" ]; do
  sleep 2
  STATE_RES=$(curl -s -X GET "$CONSUMER_API/contractnegotiations/$NEGOTIATION_ID" -H "X-Api-Key: $API_KEY")
  STATE=$(echo $STATE_RES | jq -r '.state')
  echo "   Current State: $STATE"
done

AGREEMENT_ID=$(echo $STATE_RES | jq -r '.contractAgreementId')
echo "✅ Contract Agreement established! ID: $AGREEMENT_ID"

# ------------------------------------------
# 3. CONSUMER TRANSFER
# ------------------------------------------
echo -e "\n🚀 5. Initiating Transfer Process (HttpData-PULL)..."
TRANSFER_RES=$(curl -s -X POST "$CONSUMER_API/transferprocesses" \
  -H "X-Api-Key: $API_KEY" \
  -H "Content-Type: application/json" \
  -d '{
    "@context": { "@vocab": "https://w3id.org/edc/v0.0.1/ns/" },
    "@type": "TransferRequestDto",
    "connectorId": "provider",
    "counterPartyAddress": "http://provider-connector:19194/protocol",
    "contractId": "'$AGREEMENT_ID'",
    "protocol": "dataspace-protocol-http",
    "transferType": "HttpData-PULL"
  }')

TRANSFER_ID=$(echo $TRANSFER_RES | jq -r '."@id"')
echo "✓ Transfer started with ID: $TRANSFER_ID"

echo "⏳ Waiting for transfer to reach STARTED state..."
T_STATE=""
while [ "$T_STATE" != "STARTED" ]; do
  sleep 2
  T_STATE_RES=$(curl -s -X GET "$CONSUMER_API/transferprocesses/$TRANSFER_ID" -H "X-Api-Key: $API_KEY")
  T_STATE=$(echo $T_STATE_RES | jq -r '.state')
  echo "   Current State: $T_STATE"
done
echo "✅ Transfer is active!"

# ------------------------------------------
# 4. FETCH DATA
# ------------------------------------------
echo -e "\n🔑 6. Fetching EDR Proxy Token..."
EDR_RES=$(curl -s -X GET "$CONSUMER_API/edrs/$TRANSFER_ID/dataaddress" -H "X-Api-Key: $API_KEY")
TOKEN=$(echo $EDR_RES | jq -r '.authorization')

if [ "$TOKEN" == "null" ] || [ -z "$TOKEN" ]; then
  echo "❌ Failed to retrieve token. Check provider proxy extension logs."
  exit 1
fi
echo "✓ Token acquired."

echo -e "\n🌎 7. Pulling Geodata through Provider Proxy..."
echo "--------------------------------------------------------"
curl -s -X GET "$PROXY_URL" -H "Authorization: $TOKEN" | jq .
echo -e "\n--------------------------------------------------------"
echo "🎉 Data flow complete!"