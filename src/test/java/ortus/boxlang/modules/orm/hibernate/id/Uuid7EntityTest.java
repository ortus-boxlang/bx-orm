/**
 * [BoxLang]
 *
 * Copyright [2023] [Ortus Solutions, Corp]
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package ortus.boxlang.modules.orm.hibernate.id;

import static com.google.common.truth.Truth.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import ortus.boxlang.runtime.scopes.Key;
import ortus.boxlang.runtime.types.Array;
import tools.BaseORMTest;

/**
 * {@code generator="uuid7"} end to end on MySQL: ids are assigned on save, are version 7, increase in save order, are the
 * values stored in the column, and load back by primary key ({@code Uuid7Thing} in the test app).
 */
public class Uuid7EntityTest extends BaseORMTest {

	@DisplayName( "entitySave() assigns time-ordered UUID version 7 ids that are stored and load back by primary key" )
	@Test
	public void testSaveAndLoad() {
		// @formatter:off
		instance.executeSource( """
			ids = [];
			transaction {
				for ( i = 1; i <= 3; i++ ) {
					thing = entityNew( "Uuid7Thing", { name : "uuid7-" & i } );
					entitySave( thing );
					ids.append( thing.getId() );
				}
			}
			ormClearSession();

			stored    = queryExecute( "SELECT id FROM uuid7_things WHERE id = :id", { id : ids[ 2 ] } ).id;
			loaded    = entityLoadByPK( "Uuid7Thing", ids[ 2 ] );
			loadedName = loaded.getName();
			viaHql    = ormExecuteQuery( "FROM Uuid7Thing WHERE id = :id", { id : ids[ 3 ] }, true ).getName();
			viaFilter = entityLoad( "Uuid7Thing", { id : ids[ 1 ] }, true ).getName();
			""", context );
		// @formatter:on
		Array ids = variables.getAsArray( Key.of( "ids" ) );
		assertThat( ids.size() ).isEqualTo( 3 );
		String previous = "";
		for ( Object id : ids ) {
			String text = id.toString();
			assertThat( text ).hasLength( 36 );
			assertThat( UUID.fromString( text ).version() ).isEqualTo( 7 );
			assertThat( text.compareTo( previous ) ).isGreaterThan( 0 );
			previous = text;
		}
		assertThat( variables.getAsString( Key.of( "stored" ) ) ).isEqualTo( ids.get( 1 ).toString() );
		assertThat( variables.getAsString( Key.of( "loadedName" ) ) ).isEqualTo( "uuid7-2" );
		assertThat( variables.getAsString( Key.of( "viaHql" ) ) ).isEqualTo( "uuid7-3" );
		assertThat( variables.getAsString( Key.of( "viaFilter" ) ) ).isEqualTo( "uuid7-1" );
	}

	@DisplayName( "Updating an entity keeps its uuid7 id: the id is only generated on insert" )
	@Test
	public void testGeneratedOnInsertOnly() {
		// @formatter:off
		instance.executeSource( """
			transaction {
				thing = entityNew( "Uuid7Thing", { name : "uuid7-update" } );
				entitySave( thing );
				firstId = thing.getId();
			}
			ormClearSession();
			transaction {
				again = entityLoadByPK( "Uuid7Thing", firstId );
				again.setName( "uuid7-updated" );
				entitySave( again );
			}
			ormClearSession();
			reloaded    = entityLoadByPK( "Uuid7Thing", firstId );
			afterUpdate = reloaded.getName();
			idAfter     = reloaded.getId();
			""", context );
		// @formatter:on
		assertThat( variables.getAsString( Key.of( "afterUpdate" ) ) ).isEqualTo( "uuid7-updated" );
		assertThat( variables.getAsString( Key.of( "idAfter" ) ) ).isEqualTo( variables.getAsString( Key.of( "firstId" ) ) );
	}
}
