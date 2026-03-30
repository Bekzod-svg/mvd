package org.eclipse.edc;

import org.eclipse.edc.connector.controlplane.catalog.spi.policy.CatalogPolicyContext;
import org.eclipse.edc.connector.controlplane.contract.spi.policy.ContractNegotiationPolicyContext;
import org.eclipse.edc.policy.engine.spi.PolicyEngine;
import org.eclipse.edc.policy.engine.spi.RuleBindingRegistry;
import org.eclipse.edc.policy.model.Operator;
import org.eclipse.edc.policy.model.Permission;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.spi.system.ServiceExtensionContext;

import java.util.Map;
import java.util.Objects;

import static org.eclipse.edc.connector.controlplane.catalog.spi.policy.CatalogPolicyContext.CATALOG_SCOPE;
import static org.eclipse.edc.connector.controlplane.contract.spi.policy.ContractNegotiationPolicyContext.NEGOTIATION_SCOPE;
import static org.eclipse.edc.policy.engine.spi.PolicyEngine.ALL_SCOPES;
import static org.eclipse.edc.jsonld.spi.PropertyAndTypeNames.ODRL_USE_ACTION_ATTRIBUTE;


public class PolicyExtension implements ServiceExtension {

    private static final String REGION_OPERAND = "region";
    private static final String CLIENT_ID_OPERAND = "client_id";

    @Inject
    private RuleBindingRegistry ruleBindingRegistry;

    @Inject
    private PolicyEngine policyEngine;

    @Override
    public String name() {
        return "Cadastral Data Policy Extension";
    }

    @Override
    public void initialize(ServiceExtensionContext context) {
        Monitor monitor = context.getMonitor();
        monitor.info("Initializing Cadastral Policy Extension...");

        ruleBindingRegistry.bind(ODRL_USE_ACTION_ATTRIBUTE, ALL_SCOPES);
        // Bind REGION
        ruleBindingRegistry.bind(REGION_OPERAND, CATALOG_SCOPE);
        ruleBindingRegistry.bind(REGION_OPERAND, NEGOTIATION_SCOPE);

        // Bind SECTOR
        ruleBindingRegistry.bind(CLIENT_ID_OPERAND, CATALOG_SCOPE);
        ruleBindingRegistry.bind(CLIENT_ID_OPERAND, NEGOTIATION_SCOPE);

        // Register REGION evaluation
        policyEngine.registerFunction(CatalogPolicyContext.class, Permission.class, REGION_OPERAND,
            (operator, rightValue, rule, ctx) -> evaluateClaim(monitor, operator, rightValue, ctx.participantAgent().getClaims(), "region"));
        
        policyEngine.registerFunction(ContractNegotiationPolicyContext.class, Permission.class, REGION_OPERAND,
            (operator, rightValue, rule, ctx) -> evaluateClaim(monitor, operator, rightValue, ctx.participantAgent().getClaims(), "region"));

        // Register SECTOR evaluation
        policyEngine.registerFunction(CatalogPolicyContext.class, Permission.class, CLIENT_ID_OPERAND,
            (operator, rightValue, rule, ctx) -> evaluateClaim(monitor, operator, rightValue, ctx.participantAgent().getClaims(), "client_id"));
        
        policyEngine.registerFunction(ContractNegotiationPolicyContext.class, Permission.class, CLIENT_ID_OPERAND,
            (operator, rightValue, rule, ctx) -> evaluateClaim(monitor, operator, rightValue, ctx.participantAgent().getClaims(), "client_id"));

        monitor.info("✓ Region and Sector constraints successfully registered.");
    }

    // Helper method to evaluate the claims map directly without generic context bounds
    private boolean evaluateClaim(Monitor monitor, Operator operator, Object rightValue, Map<String, Object> claims, String claimKey) {
        monitor.info("\n====== POLICY EVALUATION DEBUG ======");
        monitor.info("Evaluating Constraint : " + claimKey);
        monitor.info("Required Value (Right): " + rightValue);
        monitor.info("Operator Used         : " + operator);
        monitor.info("Incoming Token Claims : " + claims.toString());

        var claimValue = claims.get(claimKey);
        monitor.info("Extracted Token Value : " + claimValue);

        if (claimValue == null) {
            monitor.warning("RESULT: FAILED - '" + claimKey + "' claim is completely missing from the requester's token.");
            monitor.info("=====================================\n");
            return false;
        }

        if (operator == Operator.EQ) {
            boolean isMatch = Objects.equals(rightValue.toString(), claimValue.toString());
            if (isMatch) {
                monitor.info("RESULT: PASSED - Values match.");
            } else {
                monitor.warning("RESULT: FAILED - Token value '" + claimValue + "' does not match required '" + rightValue + "'.");
            }
            monitor.info("=====================================\n");
            return isMatch;
        }
        
        monitor.warning("RESULT: FAILED - Unsupported operator: " + operator);
        monitor.info("=====================================\n");
        return false;
    }
}