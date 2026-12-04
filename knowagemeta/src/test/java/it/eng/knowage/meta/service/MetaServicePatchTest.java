/*
 * Knowage, Open Source Business Intelligence suite
 * Copyright (C) 2016 Engineering Ingegneria Informatica S.p.A.
 *
 * Knowage is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Knowage is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package it.eng.knowage.meta.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import it.eng.knowage.meta.model.Model;
import it.eng.knowage.meta.model.ModelFactory;
import it.eng.knowage.meta.model.ModelProperty;
import it.eng.knowage.meta.model.business.BusinessModel;
import it.eng.knowage.meta.model.business.BusinessModelFactory;
import it.eng.knowage.meta.model.business.BusinessTable;
import it.eng.spagobi.utilities.exceptions.SpagoBIException;
import junit.framework.TestCase;

public class MetaServicePatchTest extends TestCase {
    private final MetaService service = new MetaService();
    private final ObjectMapper mapper = new ObjectMapper();
    private Model model;
    private BusinessTable table;

    @Override
    protected void setUp() {
        model = ModelFactory.eINSTANCE.createModel();
        BusinessModel businessModel = BusinessModelFactory.eINSTANCE.createBusinessModel();
        table = BusinessModelFactory.eINSTANCE.createBusinessTable();
        table.setName("Original");
        businessModel.getTables().add(table);
        model.getBusinessModels().add(businessModel);
    }

    public void testCanUpdateTableAndDottedProperty() throws Exception {
        ModelProperty property = ModelFactory.eINSTANCE.createModelProperty();
        property.setValue("true");
        table.getProperties().put("structural.visible", property);

        service.applyPatch(mapper.createArrayNode()
                .add(operation("replace", "/businessModels/0/name").put("value", "Updated"))
                .add(operation("replace", "/businessModels/0/properties/0/structural.visible/value").put("value", "false")),
                model);

        assertEquals("Updated", table.getName());
        assertEquals("false", property.getValue());
    }

    public void testRejectsXPathSyntaxInPatchDestination() throws Exception {
        assertRejected(operation("replace", "/businessModels/0/name[1]").put("value", "Updated"),
                "Invalid model patch path");
    }

    public void testRejectsXPathSyntaxInMoveSource() throws Exception {
        assertRejected(operation("move", "/businessModels/0/name").put("from", "/businessModels/*/name"),
                "Invalid model patch path");
    }

    public void testRejectsXPathSyntaxInNestedAddKey() throws Exception {
        ObjectNode add = operation("add", "/businessModels/0");
        add.putObject("value").put("name[1]", "Updated");
        assertRejected(add, "Invalid model patch property name");
    }

    private ObjectNode operation(String op, String path) {
        return mapper.createObjectNode().put("op", op).put("path", path);
    }

    private void assertRejected(ObjectNode operation, String message) throws Exception {
        try {
            service.applyPatch(mapper.createArrayNode().add(operation), model);
            fail("Expected the invalid patch to be rejected");
        } catch (SpagoBIException e) {
            assertEquals(message, e.getMessage());
        }
        assertEquals("Original", table.getName());
    }
}
