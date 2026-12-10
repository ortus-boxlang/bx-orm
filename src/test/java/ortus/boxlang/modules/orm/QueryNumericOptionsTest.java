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
package ortus.boxlang.modules.orm;

import static com.google.common.truth.Truth.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import ortus.boxlang.compiler.parser.BoxSourceType;
import ortus.boxlang.runtime.scopes.Key;
import tools.BaseORMTest;

/**
 * BLMODULES-337: maxResults and offset accept any BoxLang number or numeric string, such as the result of arithmetic
 * (a BigDecimal) or a form value ("9"), not only a Java Integer.
 */
@DisplayName( "maxResults and offset accept BoxLang numbers and numeric strings" )
public class QueryNumericOptionsTest extends BaseORMTest {

	/**
	 * {@code ormExecuteQuery()} accepts a computed number and a numeric string for {@code maxResults} and {@code offset}.
	 */
	@DisplayName( "ormExecuteQuery with computed and string options" )
	@Test
	public void testORMExecuteQuery() {
		instance.executeSource( """
		                        computed = ormExecuteQuery( "FROM Manufacturer", {}, false, { maxResults : 1 * 1 } ).len();
		                        text     = ormExecuteQuery( "FROM Manufacturer", {}, false, { maxResults : "1" } ).len();
		                        all      = ormExecuteQuery( "FROM Manufacturer" ).len();
		                        offset   = ormExecuteQuery( "FROM Manufacturer", {}, false, { offset : 2 * 1 - 1 } ).len();
		                        """, context );
		int all = ( Integer ) variables.get( Key.of( "all" ) );
		assertThat( all ).isGreaterThan( 1 );
		assertThat( variables.get( Key.of( "computed" ) ) ).isEqualTo( 1 );
		assertThat( variables.get( Key.of( "text" ) ) ).isEqualTo( 1 );
		assertThat( variables.get( Key.of( "offset" ) ) ).isEqualTo( all - 1 );
	}

	/**
	 * A {@code dbtype="hql"} query accepts a computed number and numeric strings in {@code ormoptions}.
	 */
	@DisplayName( "cfquery dbtype=hql ormoptions with computed and string options" )
	@Test
	public void testCFQueryORMOptions() {
		// @formatter:off
		instance.executeSource( """
		<cfquery name="computed" dbtype="hql" ormoptions="#{ maxresults = 9 * 0 + 1 }#">FROM Manufacturer</cfquery>
		<cfquery name="text" dbtype="hql" ormoptions="#{ maxresults = '1', offset = '0' }#">FROM Manufacturer</cfquery>
		""", context, BoxSourceType.CFTEMPLATE );
		// @formatter:on
		assertThat( variables.getAsArray( Key.of( "computed" ) ).size() ).isEqualTo( 1 );
		assertThat( variables.getAsArray( Key.of( "text" ) ).size() ).isEqualTo( 1 );
	}

	/**
	 * {@code entityLoad()} accepts a computed number and numeric strings for {@code maxResults} and {@code offset}.
	 */
	@DisplayName( "entityLoad with computed and string options" )
	@Test
	public void testEntityLoadOptions() {
		instance.executeSource( """
		                        computed = entityLoad( "Manufacturer", {}, "", { maxResults : 1 * 1 } ).len();
		                        text     = entityLoad( "Manufacturer", {}, "", { maxResults : "1", offset : "1" } ).len();
		                        """, context );
		assertThat( variables.get( Key.of( "computed" ) ) ).isEqualTo( 1 );
		assertThat( variables.get( Key.of( "text" ) ) ).isEqualTo( 1 );
	}
}
