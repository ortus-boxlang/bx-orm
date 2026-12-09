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
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import ortus.boxlang.compiler.parser.BoxSourceType;
import ortus.boxlang.runtime.scopes.Key;
import ortus.boxlang.runtime.types.exceptions.BoxRuntimeException;
import tools.BaseORMTest;

/**
 * BLMODULES-335 and BLMODULES-336: HQL that compares a boolean property with {@code 1} / {@code 0}, or a to-one
 * association with an id, written as a literal. Hibernate 5 accepted both; Hibernate 7 rejects them as type mismatches,
 * while the same values passed as parameters work.
 * <p>
 * Each test writes its rows in a transaction and rolls it back, so nothing is left in the database.
 */
@DisplayName( "HQL compares booleans and to-one associations with integer literals" )
public class HQLLiteralComparisonTest extends BaseORMTest {

	/** Seeds two blogs with one post each: a released post in Alpha and a draft in Beta. */
	private static final String SEED = """
	                                   alpha = entityNew( "GxBlog", { BlogName : "Alpha" } );
	                                   beta  = entityNew( "GxBlog", { BlogName : "Beta" } );
	                                   entitySave( alpha );
	                                   entitySave( beta );
	                                   live  = entityNew( "GxPost", { Title : "Live", Released : true } );
	                                   draft = entityNew( "GxPost", { Title : "Draft", Released : false } );
	                                   live.setBlogRef( alpha );
	                                   draft.setBlogRef( beta );
	                                   entitySave( live );
	                                   entitySave( draft );
	                                   a = alpha.getBlogId();
	                                   b = beta.getBlogId();
	                                   titles = ( hql, params = {} ) => ormExecuteQuery( hql, params ).filter( ( t ) => t == "Live" || t == "Draft" ).sort( "text" ).toList();
	                                   """;

	private void run( String body ) {
		instance.executeSource( "transaction {\n" + SEED + body + "\ntransactionRollback();\n}", context );
	}

	private String var( String name ) {
		return variables.getAsString( Key.of( name ) );
	}

	@DisplayName( "BLMODULES-335: a boolean property compared with 1 and 0" )
	@Test
	public void testBooleanLiterals() {
		run( """
		     one     = titles( "SELECT p.Title FROM GxPost p WHERE p.Released = 1" );
		     zero    = titles( "SELECT p.Title FROM GxPost p WHERE p.Released = 0" );
		     notOne  = titles( "SELECT p.Title FROM GxPost p WHERE p.Released <> 1" );
		     bang    = titles( "SELECT p.Title FROM GxPost p WHERE p.Released != 0" );
		     flipped = titles( "SELECT p.Title FROM GxPost p WHERE 1 = p.Released" );
		     bare    = titles( "SELECT Title FROM GxPost WHERE Released = 1" );
		     """ );
		assertThat( var( "one" ) ).isEqualTo( "Live" );
		assertThat( var( "zero" ) ).isEqualTo( "Draft" );
		assertThat( var( "notOne" ) ).isEqualTo( "Draft" );
		assertThat( var( "bang" ) ).isEqualTo( "Live" );
		assertThat( var( "flipped" ) ).isEqualTo( "Live" );
		assertThat( var( "bare" ) ).isEqualTo( "Live" );
	}

	@DisplayName( "BLMODULES-336: a many-to-one compared with an id literal" )
	@Test
	public void testToOneLiterals() {
		run( """
		     eq      = titles( "SELECT p.Title FROM GxPost p WHERE p.BlogRef = #a#" );
		     ne      = titles( "SELECT p.Title FROM GxPost p WHERE p.BlogRef <> #a#" );
		     flipped = titles( "SELECT p.Title FROM GxPost p WHERE #b# = p.BlogRef" );
		     """ );
		assertThat( var( "eq" ) ).isEqualTo( "Live" );
		assertThat( var( "ne" ) ).isEqualTo( "Draft" );
		assertThat( var( "flipped" ) ).isEqualTo( "Draft" );
	}

	@DisplayName( "literals mixed with named and positional parameters" )
	@Test
	public void testWithParameters() {
		run( """
		     named      = titles( "SELECT p.Title FROM GxPost p WHERE p.Released = 1 AND p.Title = :t", { t : "Live" } );
		     positional = titles( "SELECT p.Title FROM GxPost p WHERE p.BlogRef = #b# AND p.Title = ?1", [ "Draft" ] );
		     """ );
		assertThat( var( "named" ) ).isEqualTo( "Live" );
		assertThat( var( "positional" ) ).isEqualTo( "Draft" );
	}

	@DisplayName( "a literal inside a string is left alone" )
	@Test
	public void testStringLiteralUntouched() {
		run( """
		     result = titles( "SELECT p.Title FROM GxPost p WHERE p.Released = 1 AND p.Title <> 'x = 1'" );
		     """ );
		assertThat( var( "result" ) ).isEqualTo( "Live" );
	}

	@DisplayName( "a dbtype=hql query with the literal forms" )
	@Test
	public void testCFQuery() {
		// @formatter:off
		instance.executeSource( """
		<cftransaction>
			<cfset alpha = entityNew( "GxBlog", { BlogName : "Alpha" } )>
			<cfset entitySave( alpha )>
			<cfset live = entityNew( "GxPost", { Title : "Live", Released : true } )>
			<cfset live.setBlogRef( alpha )>
			<cfset entitySave( live )>
			<cfquery name="result" dbtype="hql">
				SELECT p.Title FROM GxPost p WHERE p.Released = 1 AND p.BlogRef = #alpha.getBlogId()#
			</cfquery>
			<cftransaction action="rollback" />
		</cftransaction>
		""", context, BoxSourceType.CFTEMPLATE );
		// @formatter:on
		assertThat( variables.getAsArray( result ).size() ).isEqualTo( 1 );
		assertThat( variables.getAsArray( result ).get( 0 ) ).isEqualTo( "Live" );
	}

	@DisplayName( "a mismatch that is not an integer literal still fails" )
	@Test
	public void testOtherMismatchStillFails() {
		assertThrows( BoxRuntimeException.class,
		    () -> instance.executeSource( "ormExecuteQuery( \"FROM GxPost p WHERE p.BlogRef = 'Alpha'\" );", context ) );
	}
}
